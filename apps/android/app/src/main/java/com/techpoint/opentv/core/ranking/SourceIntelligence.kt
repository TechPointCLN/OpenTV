package com.techpoint.opentv.core.ranking

import android.content.Context
import com.techpoint.opentv.core.model.InstalledPlugin
import com.techpoint.opentv.core.model.MediaItem
import com.techpoint.opentv.core.model.StreamSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Adaptive local source router & circuit breaker (1:1 mirror of desktop `sourceIntelligence.ts`).
 *
 * Tracks per-(addonId, contentCategory) latency, hit rate, real playback success (>=30 s without
 * error or early manual switch) and consecutive failures. Persists to a tiny JSON file in app
 * storage so Fire TV / Android TV gets faster every session instead of re-hammering dead sites.
 */
object SourceIntelligence {

    enum class ContentCategory {
        MOVIE_RECENT,
        MOVIE_CLASSIC,
        SERIES,
        ANIME,
        KIDS,
    }

    @Serializable
    data class AddonCategoryStats(
        val queries: Int = 0,
        val hits: Int = 0,
        val avgLatencyMs: Long = 0L,
        val playStarts: Int = 0,
        val playSuccesses: Int = 0,
        val langHits: Int = 0,
        val langChecks: Int = 0,
        val consecutiveFailures: Int = 0,
        val cooldownUntil: Long = 0L,
        val cooldownLevel: Int = 0,
        val updatedAt: Long = 0L,
    )

    @Serializable
    data class RemoteSourceHealth(
        val version: Int = 1,
        val updatedAt: String = "",
        val hints: Map<String, List<String>> = emptyMap(),
        val degraded: List<String> = emptyList(),
        val disabled: List<String> = emptyList(),
        val fetchedAt: Long = 0L,
    )

    private const val REMOTE_HINTS_URL =
        "https://raw.githubusercontent.com/TechPointCLN/opentv-sources/main/source-health.json"
    private const val REMOTE_HINTS_TTL_MS = 6L * 60L * 60_000L

    private val cooldownStepsMs = longArrayOf(
        30L * 60_000L,       // 30 min
        2L * 60L * 60_000L,  // 2 h
        12L * 60L * 60_000L, // 12 h
    )
    private const val FAILURE_THRESHOLD = 3
    private const val EMA_ALPHA = 0.3

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val stats = ConcurrentHashMap<String, AddonCategoryStats>()
    @Volatile
    private var storeFile: File? = null
    @Volatile
    private var remoteHintsFile: File? = null
    @Volatile
    private var remoteHints: RemoteSourceHealth? = null
    @Volatile
    private var remoteFetchRunning = false

    // ---- Short-TTL resolved-source cache (direct: 25 min, torrents: 12 h) ----
    private data class CacheEntry(val sources: List<StreamSource>, val savedAt: Long, val hasDirect: Boolean)
    private const val DIRECT_CACHE_TTL_MS = 25L * 60_000L
    private const val TORRENT_CACHE_TTL_MS = 12L * 60L * 60_000L
    private val sourceCache = ConcurrentHashMap<String, CacheEntry>()

    fun init(context: Context) {
        val file = File(context.filesDir, "source_intelligence_v1.json")
        val hintsFile = File(context.filesDir, "source_health_remote_v1.json")
        storeFile = file
        remoteHintsFile = hintsFile
        runCatching {
            if (file.isFile) {
                val map = json.decodeFromString<Map<String, AddonCategoryStats>>(file.readText())
                stats.clear()
                stats.putAll(map)
            }
        }
        runCatching {
            if (hintsFile.isFile) {
                remoteHints = json.decodeFromString<RemoteSourceHealth>(hintsFile.readText())
            }
        }
        refreshRemoteHintsAsync()
    }

    /**
     * Stale-While-Revalidate background refresh of `config/source-health.json` (0 ms startup delay).
     * Runs on a low-priority daemon thread with a 4 s timeout; offline failures are ignored silently.
     */
    fun refreshRemoteHintsAsync(now: Long = System.currentTimeMillis()) {
        if (remoteFetchRunning) return
        val cached = remoteHints
        if (cached != null && cached.fetchedAt > 0L && now - cached.fetchedAt < REMOTE_HINTS_TTL_MS) return
        remoteFetchRunning = true
        Thread({
            try {
                val conn = (java.net.URL(REMOTE_HINTS_URL).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 4_000
                    readTimeout = 4_000
                    requestMethod = "GET"
                    setRequestProperty("Cache-Control", "no-cache")
                }
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val parsed = json.decodeFromString<RemoteSourceHealth>(body)
                        .copy(fetchedAt = System.currentTimeMillis())
                    remoteHints = parsed
                    remoteHintsFile?.writeText(json.encodeToString(parsed))
                }
                conn.disconnect()
            } catch (_: Throwable) {
                // Offline or unreachable: keep local cache + device learning.
            } finally {
                remoteFetchRunning = false
            }
        }, "opentv-source-hints").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
    }

    private fun remoteHintAdjustment(addonId: String, category: ContentCategory): Double {
        val h = remoteHints ?: return 0.0
        val low = addonId.lowercase()
        if (h.disabled.any { low.contains(it.lowercase()) }) return -90.0
        if (h.degraded.any { low.contains(it.lowercase()) }) return -35.0
        val catKey = category.name.lowercase()
        val list = h.hints[catKey].orEmpty()
        val idx = list.indexOfFirst { low.contains(it.lowercase()) }
        if (idx < 0) return 0.0
        return (24.0 - idx * 5.0).coerceAtLeast(4.0)
    }

    private fun persistAsync() {
        val file = storeFile ?: return
        val snapshot = HashMap(stats)
        runCatching {
            file.writeText(json.encodeToString(snapshot))
        }
    }

    private fun keyOf(addonId: String, category: ContentCategory): String = "$addonId::${category.name}"

    fun classifyTitle(item: MediaItem, nowYear: Int = Calendar.getInstance().get(Calendar.YEAR)): ContentCategory {
        if (item.isAnime || item.type == "anime") return ContentCategory.ANIME
        if (item.genres.any { it.trim().equals("kids", true) || it.trim().equals("infantil", true) }) {
            return ContentCategory.KIDS
        }
        if (item.isSeries || item.type == "series") return ContentCategory.SERIES
        val year = item.year.take(4).toIntOrNull()
        return if (year != null && year >= nowYear - 3) ContentCategory.MOVIE_RECENT else ContentCategory.MOVIE_CLASSIC
    }

    fun getStats(addonId: String, category: ContentCategory): AddonCategoryStats =
        stats[keyOf(addonId, category)] ?: AddonCategoryStats()

    fun isInCooldown(addonId: String, category: ContentCategory, now: Long = System.currentTimeMillis()): Boolean =
        getStats(addonId, category).cooldownUntil > now

    fun recordQueryOutcome(
        addonId: String,
        category: ContentCategory,
        foundCount: Int,
        latencyMs: Long,
        matchedPrefLang: Boolean? = null,
        failed: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ) {
        if (addonId.isBlank()) return
        val k = keyOf(addonId, category)
        val prev = stats[k] ?: AddonCategoryStats()
        val nextLatency = when {
            latencyMs <= 0L -> prev.avgLatencyMs
            prev.avgLatencyMs <= 0L -> latencyMs
            else -> ((prev.avgLatencyMs * (1.0 - EMA_ALPHA)) + (latencyMs * EMA_ALPHA)).toLong()
        }
        val next = if (failed) {
            val fails = prev.consecutiveFailures + 1
            val (cdUntil, cdLevel) = if (fails >= FAILURE_THRESHOLD) {
                val idx = prev.cooldownLevel.coerceAtMost(cooldownStepsMs.lastIndex)
                (now + cooldownStepsMs[idx]) to (prev.cooldownLevel + 1).coerceAtMost(cooldownStepsMs.lastIndex)
            } else {
                prev.cooldownUntil to prev.cooldownLevel
            }
            prev.copy(
                queries = prev.queries + 1,
                avgLatencyMs = nextLatency,
                consecutiveFailures = fails,
                cooldownUntil = cdUntil,
                cooldownLevel = cdLevel,
                updatedAt = now,
            )
        } else {
            prev.copy(
                queries = prev.queries + 1,
                hits = prev.hits + if (foundCount > 0) 1 else 0,
                avgLatencyMs = nextLatency,
                langChecks = prev.langChecks + if (foundCount > 0 && matchedPrefLang != null) 1 else 0,
                langHits = prev.langHits + if (foundCount > 0 && matchedPrefLang == true) 1 else 0,
                consecutiveFailures = 0,
                cooldownUntil = 0L,
                cooldownLevel = 0,
                updatedAt = now,
            )
        }
        stats[k] = next
        persistAsync()
    }

    fun recordPlayOutcome(
        addonId: String,
        category: ContentCategory,
        success: Boolean,
        now: Long = System.currentTimeMillis(),
    ) {
        if (addonId.isBlank()) return
        val k = keyOf(addonId, category)
        val prev = stats[k] ?: AddonCategoryStats()
        val next = if (success) {
            prev.copy(
                playStarts = prev.playStarts + 1,
                playSuccesses = prev.playSuccesses + 1,
                consecutiveFailures = 0,
                cooldownUntil = 0L,
                cooldownLevel = 0,
                updatedAt = now,
            )
        } else {
            val fails = prev.consecutiveFailures + 1
            val (cdUntil, cdLevel) = if (fails >= FAILURE_THRESHOLD) {
                val idx = prev.cooldownLevel.coerceAtMost(cooldownStepsMs.lastIndex)
                (now + cooldownStepsMs[idx]) to (prev.cooldownLevel + 1).coerceAtMost(cooldownStepsMs.lastIndex)
            } else {
                prev.cooldownUntil to prev.cooldownLevel
            }
            prev.copy(
                playStarts = prev.playStarts + 1,
                consecutiveFailures = fails,
                cooldownUntil = cdUntil,
                cooldownLevel = cdLevel,
                updatedAt = now,
            )
        }
        stats[k] = next
        persistAsync()
    }

    fun pluginPriorityScore(
        addonId: String,
        category: ContentCategory,
        now: Long = System.currentTimeMillis(),
    ): Double {
        val st = getStats(addonId, category)
        val remoteAdj = remoteHintAdjustment(addonId, category)
        if (st.queries == 0) return 55.0 + remoteAdj
        val hitRate = (st.hits + 1.0) / (st.queries + 2.0)
        val playRate = if (st.playStarts > 0) (st.playSuccesses + 1.0) / (st.playStarts + 2.0) else 0.65
        val langRate = if (st.langChecks > 0) (st.langHits + 1.0) / (st.langChecks + 2.0) else 0.55
        val latency = if (st.avgLatencyMs > 0L) st.avgLatencyMs.toDouble() else 4500.0
        val speedScore = (((12_000.0 - latency) / 10_000.0) * 25.0).coerceIn(0.0, 25.0)
        val remoteWeight = if (st.queries >= 2 && remoteAdj > 0.0) 0.25 else 1.0
        var score = hitRate * 35.0 + playRate * 30.0 + langRate * 20.0 + speedScore + remoteAdj * remoteWeight
        if (st.consecutiveFailures > 0) score -= st.consecutiveFailures * 18.0
        if (st.cooldownUntil > now) score -= 100.0
        return score
    }

    fun intelligenceScoreBonus(
        addonId: String,
        category: ContentCategory,
        now: Long = System.currentTimeMillis(),
    ): Double {
        val st = getStats(addonId, category)
        if (st.queries == 0 && st.playStarts == 0) return 0.0
        var bonus = 0.0
        if (st.playStarts > 0) {
            val playRate = st.playSuccesses.toDouble() / st.playStarts.toDouble()
            bonus += ((playRate - 0.5) * 160.0).roundToInt()
        }
        if (st.queries >= 2) {
            val hitRate = st.hits.toDouble() / st.queries.toDouble()
            bonus += ((hitRate - 0.5) * 80.0).roundToInt()
        }
        if (st.avgLatencyMs > 0L) {
            if (st.avgLatencyMs <= 2500L) bonus += 35.0
            else if (st.avgLatencyMs >= 10_000L) bonus -= 40.0
        }
        if (st.cooldownUntil > now) bonus -= 120.0
        return bonus.coerceIn(-200.0, 150.0)
    }

    data class PluginWaves(
        val wave1: List<InstalledPlugin>,
        val wave2: List<InstalledPlugin>,
        val wave3: List<InstalledPlugin>,
        val skipped: List<InstalledPlugin>,
    )

    fun planPluginWaves(
        jsPlugins: List<InstalledPlugin>,
        category: ContentCategory,
        ignoreCooldown: Boolean = false,
        wave1Size: Int = 2,
        wave2Size: Int = 2,
        now: Long = System.currentTimeMillis(),
    ): PluginWaves {
        val eligible = ArrayList<InstalledPlugin>()
        val skipped = ArrayList<InstalledPlugin>()
        for (p in jsPlugins) {
            if (!ignoreCooldown && isInCooldown(p.id, category, now)) skipped.add(p) else eligible.add(p)
        }
        val pool = if (eligible.isNotEmpty()) eligible else skipped
        val finalSkipped = if (eligible.isNotEmpty()) skipped else emptyList()
        val sorted = pool.sortedByDescending { pluginPriorityScore(it.id, category, now) }
        return PluginWaves(
            wave1 = sorted.take(wave1Size),
            wave2 = sorted.drop(wave1Size).take(wave2Size),
            wave3 = sorted.drop(wave1Size + wave2Size),
            skipped = finalSkipped,
        )
    }

    // ---- Resolved source TTL cache ----

    fun cacheKey(itemId: String, season: Int, episode: Int, activeSig: String = ""): String =
        if (activeSig.isEmpty()) "$itemId:$season:$episode" else "$itemId:$season:$episode|$activeSig"

    fun clearSourceCache() {
        sourceCache.clear()
    }

    fun getCachedSources(key: String, now: Long = System.currentTimeMillis()): List<StreamSource>? {
        val entry = sourceCache[key] ?: return null
        val ttl = if (entry.hasDirect) DIRECT_CACHE_TTL_MS else TORRENT_CACHE_TTL_MS
        if (now - entry.savedAt >= ttl) {
            sourceCache.remove(key)
            return null
        }
        return entry.sources
    }

    fun putCachedSources(key: String, sources: List<StreamSource>, now: Long = System.currentTimeMillis()) {
        if (sources.isEmpty()) return
        if (sourceCache.size > 32) {
            val oldestKey = sourceCache.entries.minByOrNull { it.value.savedAt }?.key
            if (oldestKey != null) sourceCache.remove(oldestKey)
        }
        sourceCache[key] = CacheEntry(
            sources = sources,
            savedAt = now,
            hasDirect = sources.any { it.isDirect },
        )
    }

    fun reset() {
        stats.clear()
        sourceCache.clear()
        remoteHints = null
        runCatching { storeFile?.delete() }
        runCatching { remoteHintsFile?.delete() }
    }
}
