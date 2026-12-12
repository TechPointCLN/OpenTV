package com.techpoint.opentv.core.live

import com.techpoint.opentv.core.addons.PluginCatalogs
import com.techpoint.opentv.core.jsplugins.JsPluginHost
import com.techpoint.opentv.core.model.EpgNowNext
import com.techpoint.opentv.core.model.EpgProgram
import com.techpoint.opentv.core.model.InstalledPlugin
import com.techpoint.opentv.core.model.LiveChannel
import com.techpoint.opentv.core.model.M3uPlaylist
import com.techpoint.opentv.service.RustServiceBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads user M3U playlists, filters adult groups, loads EPG "Ahora / Después",
 * 12h channel schedules (`epgSchedule`), and resolves live streams via Rust `opentv-core`.
 */
class LiveTvRepository(
    private val jsPlugins: JsPluginHost? = null,
) {

    private val adultGroupRe = Regex(
        // "18+" / "+18" sit outside \b: '+' is not a word char, so \b would never match around it.
        """\b(?:xxx|adult|adulto|adultos|porn|porno|erotic|erotico|onlyfans|sex|hentai|nsfw)\b|18\+|\+18""",
        RegexOption.IGNORE_CASE,
    )

    private fun isStremioLivePlugin(p: InstalledPlugin): Boolean =
        !p.disabled && p.kind == "stremio" && p.catalogs.any {
            it.type.equals("tv", ignoreCase = true) || it.type.equals("channel", ignoreCase = true)
        }

    private fun isXuperLivePlugin(p: InstalledPlugin): Boolean =
        p.kind == "kino-js" && p.rawRepoBase.isNotBlank() &&
            (p.id.contains("xuper", ignoreCase = true) || p.name.contains("xuper", ignoreCase = true))

    private data class CachedChannels(
        val key: String,
        val atMs: Long,
        val value: Pair<List<LiveChannel>, List<String>>,
    )
    @Volatile private var channelsCache: CachedChannels? = null
    private val channelsCacheTtlMs = 10 * 60_000L

    private fun channelsKey(playlists: List<M3uPlaylist>, plugins: List<InstalledPlugin>): String =
        buildString {
            playlists.forEach { append(it.id).append('|').append(it.url).append('|').append(it.enabled).append(';') }
            plugins.forEach { append(it.id).append('|').append(it.rawRepoBase).append('|').append(it.disabled).append(';') }
        }

    suspend fun loadChannels(
        playlists: List<M3uPlaylist>,
        plugins: List<InstalledPlugin> = emptyList(),
        forceRefresh: Boolean = false,
    ): Pair<List<LiveChannel>, List<String>> {
        val key = channelsKey(playlists, plugins)
        val now = System.currentTimeMillis()
        channelsCache?.takeIf { !forceRefresh && it.key == key && now - it.atMs < channelsCacheTtlMs }?.let {
            return it.value
        }
        val loaded = loadChannelsFresh(playlists, plugins)
        // Never cache an empty result: a failed Xuper/WebView call would otherwise
        // hide the channel list for the whole TTL.
        if (loaded.first.isNotEmpty()) channelsCache = CachedChannels(key, now, loaded)
        return loaded
    }

    private suspend fun loadChannelsFresh(
        playlists: List<M3uPlaylist>,
        plugins: List<InstalledPlugin>,
    ): Pair<List<LiveChannel>, List<String>> = coroutineScope {
        val enabled = playlists.filter { it.enabled && it.url.isNotBlank() }
        val liveSources = plugins.filter { !it.disabled && (it.kind == "live-web" || it.hasLive || isStremioLivePlugin(it) || isXuperLivePlugin(it)) }
        if (enabled.isEmpty() && liveSources.isEmpty()) return@coroutineScope emptyList<LiveChannel>() to emptyList()

        val epgUrls = mutableSetOf<String>()
        val jobs = enabled.map { pl ->
            async {
                val res = RustServiceBridge.callRpc(
                    "fetchM3u",
                    buildJsonObject {
                        put("url", pl.url)
                        put("allowLan", pl.allowLan)
                    },
                )
                (res["channels"] as? JsonArray).orEmpty().mapIndexedNotNull { idx, el ->
                    val o = el as? JsonObject ?: return@mapIndexedNotNull null
                    val url = o.str("url")
                    val name = o.str("name")
                    val group = o.str("group").ifBlank { "General" }
                    if (url.isBlank() || name.isBlank()) return@mapIndexedNotNull null
                    if (adultGroupRe.containsMatchIn(group) || adultGroupRe.containsMatchIn(name)) {
                        return@mapIndexedNotNull null
                    }
                    // The core reports the guide per channel (`epg`, from url-tvg / x-tvg-url).
                    val epgUrl = o.str("epg").ifBlank { o.str("epgUrl") }
                    if (epgUrl.isNotBlank()) synchronized(epgUrls) { epgUrls.add(epgUrl) }
                    LiveChannel(
                        id = "${pl.id}_$idx",
                        name = name,
                        url = url,
                        logo = o.str("logo"),
                        group = group,
                        tvgId = o.str("tvgId"),
                        tvgName = o.str("tvgName"),
                        epgUrl = epgUrl,
                        userAgent = o.str("userAgent"),
                        referrer = o.str("referrer"),
                        playlistId = pl.id,
                        allowLan = pl.allowLan,
                    )
                }
            }
        }

        val webJobs = liveSources.filter { it.kind == "live-web" }.map { plugin ->
            async {
                val res = RustServiceBridge.callRpc(
                    "liveSources",
                    buildJsonObject {
                        put("url", plugin.baseUrl.ifBlank { plugin.url })
                        put("allowLan", plugin.allowLan)
                    },
                )
                (res["channels"] as? JsonArray).orEmpty().mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val url = o.str("url")
                    val name = o.str("name")
                    val group = o.str("group").ifBlank { "En vivo" }
                    if (url.isBlank() || name.isBlank()) return@mapNotNull null
                    if (adultGroupRe.containsMatchIn(group) || adultGroupRe.containsMatchIn(name)) {
                        return@mapNotNull null
                    }
                    val epgUrl = o.str("epgUrl")
                    if (epgUrl.isNotBlank()) synchronized(epgUrls) { epgUrls.add(epgUrl) }
                    LiveChannel(
                        id = liveChannelId(plugin.id, url),
                        name = name,
                        url = url,
                        logo = o.str("logo"),
                        group = group,
                        tvgId = o.str("tvgId"),
                        tvgName = o.str("tvgName").ifBlank { name },
                        epgUrl = epgUrl,
                        userAgent = o.str("userAgent"),
                        referrer = o.str("referrer"),
                        headers = o.headerMap(),
                        playlistId = plugin.id,
                        allowLan = plugin.allowLan,
                    )
                }
            }
        }

        val stremioJobs = liveSources.filter(::isStremioLivePlugin).map { plugin ->
            async { fetchStremioTvPlugin(plugin) }
        }

        val jsJob = async { jsPlugins?.fetchLiveChannels(plugins).orEmpty() }
        val channels = (jobs + webJobs + stremioJobs).awaitAll().flatten().plus(jsJob.await()).distinctBy { it.url }
        channels to epgUrls.toList()
    }

    private suspend fun fetchJson(url: String, timeoutMs: Int = 8_000): JsonObject? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "OpenTV")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                jsonParser.parseToJsonElement(text) as? JsonObject
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private suspend fun fetchStremioTvPlugin(plugin: InstalledPlugin): List<LiveChannel> {
        val baseUrl = plugin.baseUrl.ifBlank { PluginCatalogs.stremioBaseFromUrl(plugin.url) }.trimEnd('/')
        if (baseUrl.isBlank()) return emptyList()
        val tvCats = plugin.catalogs.filter {
            it.type.equals("tv", ignoreCase = true) || it.type.equals("channel", ignoreCase = true)
        }
        if (tvCats.isEmpty()) return emptyList()

        val out = ArrayList<LiveChannel>()
        val seenIds = HashSet<String>()
        for ((idx, cat) in tvCats.take(8).withIndex()) {
            val catUrl = "$baseUrl/catalog/${enc(cat.type)}/${enc(cat.id)}.json"
            val data = fetchJson(catUrl, 8_000) ?: continue
            val metas = data["metas"] as? JsonArray ?: continue
            for (el in metas) {
                val m = el as? JsonObject ?: continue
                val metaId = m.str("id")
                val name = m.str("name")
                if (metaId.isBlank() || name.isBlank() || !seenIds.add(metaId)) continue
                val firstGenre = (m["genres"] as? JsonArray)
                    ?.firstOrNull()
                    ?.let { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                    .orEmpty()
                val group = firstGenre.ifBlank { cat.name.ifBlank { plugin.name.ifBlank { "TV en vivo" } } }
                if (adultGroupRe.containsMatchIn(name) || adultGroupRe.containsMatchIn(group)) continue
                val virtualUrl = "$STREMIO_LIVE_PREFIX${enc(baseUrl)}|${enc(cat.type)}|${enc(metaId)}"
                out += LiveChannel(
                    id = liveChannelId(plugin.id, virtualUrl),
                    name = name,
                    url = virtualUrl,
                    logo = m.str("logo").ifBlank { m.str("poster") },
                    group = group,
                    tvgId = "",
                    tvgName = name,
                    epgUrl = "",
                    playlistId = plugin.id,
                    allowLan = plugin.allowLan,
                )
            }
            if (idx == 0 && out.size >= 30) break
        }
        return out
    }

    /** Loads EPG "Ahora / Después" for the visible slice of channels (memory-friendly for TV). */
    suspend fun loadEpgNowNext(
        epgUrls: List<String>,
        channels: List<LiveChannel>,
    ): Map<String, EpgNowNext> {
        if (epgUrls.isEmpty() || channels.isEmpty()) return emptyMap()
        val ids = channels.mapNotNull { it.tvgId.ifBlank { it.tvgName.ifBlank { null } } }.distinct().take(120)
        if (ids.isEmpty()) return emptyMap()

        val out = mutableMapOf<String, EpgNowNext>()
        val nowMs = System.currentTimeMillis()
        for (epgUrl in epgUrls.take(4)) {
            val res = RustServiceBridge.callRpc(
                "epg",
                buildJsonObject {
                    put("url", epgUrl)
                    put("ids", buildJsonArray { ids.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                    put("allowLan", channels.any { it.epgUrl == epgUrl && it.allowLan })
                },
            )
            val programmes = res["programmes"] as? JsonObject ?: continue
            for ((key, value) in programmes) {
                val list = value.jsonArrayOrNull()?.mapNotNull { (it as? JsonObject)?.toProgram() }.orEmpty()
                if (list.isEmpty()) continue
                val now = list.firstOrNull { it.startMs <= nowMs && it.endMs > nowMs }
                val next = list.firstOrNull { it.startMs > (now?.startMs ?: nowMs) }
                if (now != null || next != null) {
                    out[key.lowercase(Locale.ROOT)] = EpgNowNext(now = now, next = next)
                }
            }
        }
        return out
    }

    /**
     * 12-hour schedule of a channel (`epgSchedule`); a missing or placeholder-only guide is
     * replaced by the supplementary one (`epgSupplement`).
     */
    suspend fun loadChannelSchedule12h(channel: LiveChannel): List<EpgProgram> {
        val own = try {
            loadOwnSchedule(channel)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        if (own.isNotEmpty() && !EpgPlaceholder.isPlaceholder(EpgPlaceholder.namesOf(channel), own)) return own
        val extra = loadEpgSupplement(channel)
        return extra.ifEmpty { own }
    }

    private class CachedSupplement(val atMs: Long, val items: List<EpgProgram>)

    private val supplementCache = ConcurrentHashMap<String, CachedSupplement>()

    /** Programmes of [channel] in the supplementary guide (empty when no confident match). */
    suspend fun loadEpgSupplement(channel: LiveChannel): List<EpgProgram> {
        val country = EpgPlaceholder.guessCountry(channel.tvgId, channel.playlistId, channel.epgUrl)
        val key = "$country|${channel.name}"
        val nowMs = System.currentTimeMillis()
        supplementCache[key]?.takeIf { nowMs - it.atMs < SUPPLEMENT_TTL_MS }?.let { hit ->
            return hit.items.filter { it.endMs > nowMs }
        }
        val items = try {
            val res = RustServiceBridge.callRpc(
                "epgSupplement",
                buildJsonObject {
                    put("name", channel.name)
                    put("country", country)
                },
            )
            res["programmes"].jsonArrayOrNull()?.mapNotNull { (it as? JsonObject)?.toProgram() }.orEmpty()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        if (supplementCache.size >= SUPPLEMENT_CACHE_MAX) supplementCache.clear()
        supplementCache[key] = CachedSupplement(nowMs, items)
        return items
    }

    /**
     * Now/next from the supplementary guide for the channels whose own guide is placeholder-only
     * ("Azteca UNO -1" every hour). Returns only the entries to patch into the now/next map.
     */
    suspend fun loadSupplementNowNext(
        channels: List<LiveChannel>,
        epgMap: Map<String, EpgNowNext>,
    ): Map<String, EpgNowNext> {
        val seen = HashSet<String>()
        val targets = channels.filter { ch ->
            val key = EpgPlaceholder.keyOf(ch)
            val own = epgMap[key] ?: return@filter false
            if (key in seen) return@filter false
            if (!EpgPlaceholder.isPlaceholder(EpgPlaceholder.namesOf(ch), listOf(own.now, own.next))) return@filter false
            seen.add(key)
        }.take(SUPPLEMENT_NOW_NEXT_MAX)
        val out = HashMap<String, EpgNowNext>()
        // Sequential: the core downloads the country's guide once and answers the rest from memory.
        for (ch in targets) {
            nowNextOf(loadEpgSupplement(ch))?.let { out[EpgPlaceholder.keyOf(ch)] = it }
        }
        return out
    }

    /** Now/next of a schedule at the current time, or null when it has neither. */
    fun nowNextOf(list: List<EpgProgram>): EpgNowNext? {
        val nowMs = System.currentTimeMillis()
        val now = list.firstOrNull { it.startMs <= nowMs && it.endMs > nowMs }
        val next = list.firstOrNull { it.startMs > (now?.startMs ?: nowMs) }
        return if (now != null || next != null) EpgNowNext(now = now, next = next) else null
    }

    private suspend fun loadOwnSchedule(channel: LiveChannel): List<EpgProgram> {
        val epgUrl = channel.epgUrl
        val id = channel.tvgId.ifBlank { channel.tvgName.ifBlank { channel.name } }
        if (epgUrl.isBlank() || id.isBlank()) return emptyList()

        val res = RustServiceBridge.callRpc(
            "epgSchedule",
            buildJsonObject {
                put("url", epgUrl)
                put("id", id)
                put("allowLan", channel.allowLan)
            },
        )
        return res["programmes"].jsonArrayOrNull()?.mapNotNull { (it as? JsonObject)?.toProgram() }.orEmpty()
    }

    /** Resolves a live channel URL (Stremio TV streams + Rust proxy when headers/CORS fallback needed). */
    suspend fun resolveLiveUrl(channel: LiveChannel, forceProxy: Boolean = false): String {
        var targetUrl = channel.url
        var needProxy = forceProxy
        val headers = LinkedHashMap(channel.headers)
        if (channel.userAgent.isNotBlank()) headers["User-Agent"] = channel.userAgent
        if (channel.referrer.isNotBlank()) headers["Referer"] = channel.referrer

        if (targetUrl.startsWith(STREMIO_LIVE_PREFIX)) {
            val parts = targetUrl.removePrefix(STREMIO_LIVE_PREFIX).split('|')
            if (parts.size != 3) return ""
            val baseUrl = dec(parts[0])
            val type = dec(parts[1])
            val metaId = dec(parts[2])
            val data = fetchJson("$baseUrl/stream/${enc(type)}/${enc(metaId)}.json", 10_000) ?: return ""
            val streams = data["streams"] as? JsonArray ?: return ""
            val pick = streams.mapNotNull { it as? JsonObject }
                .firstOrNull { o -> o.str("url").let { it.startsWith("http://", true) || it.startsWith("https://", true) } }
                ?: return ""
            targetUrl = pick.str("url")
            val hints = pick["behaviorHints"] as? JsonObject
            val proxyHeaders = hints?.get("proxyHeaders") as? JsonObject
            val reqHeaders = proxyHeaders?.get("request") as? JsonObject
            if (reqHeaders != null) {
                for ((k, v) in reqHeaders) {
                    val sv = (v as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (k.isNotBlank() && sv.isNotBlank()) headers[k] = sv.take(512)
                }
            }
            if (headers.isNotEmpty()) needProxy = true
        }

        if (!needProxy && headers.isEmpty()) return targetUrl

        val headerJson = buildJsonObject { headers.forEach { (key, value) -> put(key, value) } }
        val res = RustServiceBridge.callRpc(
            "resolveExternal",
            buildJsonObject {
                put("url", targetUrl)
                put("headers", headerJson)
                put("forceProxy", true)
                put("allowLan", channel.allowLan)
            },
        )
        return (res["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: (res["proxyPath"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: targetUrl
    }

    private fun JsonObject.toProgram(): EpgProgram? {
        val title = str("t").ifBlank { str("title") }
        if (title.isBlank()) return null
        return EpgProgram(
            title = title,
            description = str("d").ifBlank { str("desc").ifBlank { str("description") } },
            startMs = (this["s"] as? JsonPrimitive)?.longOrNull ?: (this["start"] as? JsonPrimitive)?.longOrNull ?: 0L,
            endMs = (this["e"] as? JsonPrimitive)?.longOrNull ?: (this["stop"] as? JsonPrimitive)?.longOrNull
                ?: (this["end"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    private fun kotlinx.serialization.json.JsonElement?.jsonArrayOrNull(): kotlinx.serialization.json.JsonArray? =
        this as? kotlinx.serialization.json.JsonArray

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.headerMap(): Map<String, String> {
        val obj = this["headers"] as? JsonObject ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((key, value) in obj) {
            val v = (value as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (key.isNotBlank() && v.isNotBlank()) out[key] = v.take(512)
        }
        return out
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun dec(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    private companion object {
        const val STREMIO_LIVE_PREFIX = "stremio-live://"
        const val SUPPLEMENT_TTL_MS = 30 * 60_000L
        const val SUPPLEMENT_CACHE_MAX = 64
        const val SUPPLEMENT_NOW_NEXT_MAX = 24
        val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
