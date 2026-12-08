package com.techpoint.opentv.core.ranking

import com.techpoint.opentv.core.model.Episode
import com.techpoint.opentv.core.model.MediaItem
import com.techpoint.opentv.core.model.SourcePrefs
import com.techpoint.opentv.core.model.StreamSource
import com.techpoint.opentv.service.DeviceMediaCaps
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln

/**
 * 1:1 Kotlin port of OpenTV's `ui/js/src/player/source-rank.js`:
 * detects audio languages (Latino / Castellano / Español / Inglés / Multi),
 * quality, HDR/Dolby/HEVC/DTS/TrueHD/CAM, size, seeders, server health,
 * Torrentio-style user preferences and parallel torrent race alternatives.
 */
object SourceRanker {
    // ---- Subtitle languages announced in a release name (same rules as the PC app) ----

    private val SubWords = setOf(
        "sub", "subs", "subt", "subtitulo", "subtítulo", "subtitulos", "subtítulos", "subtitle", "subtitles",
        "subtitulado", "subtitulada", "subtitulados", "subtituladas", "subbed",
    )
    private val SubLangWords = mapOf(
        "lat" to "latino", "latino" to "latino", "latina" to "latino", "latam" to "latino",
        "esp" to "es", "spa" to "es", "español" to "es", "espanol" to "es", "spanish" to "es", "es" to "es", "castellano" to "es",
        "eng" to "en", "english" to "en", "inglés" to "en", "ingles" to "en",
        "multi" to "multi", "varios" to "multi",
    )
    private val SubConnectors = setOf("en", "y", "and", "in", "con", "e")
    private val SubStandalone = mapOf(
        "vose" to "es", "esub" to "en", "esubs" to "en", "engsub" to "en", "engsubs" to "en",
        "multisub" to "multi", "multisubs" to "multi", "msub" to "multi", "msubs" to "multi",
    )
    private val SubOrder = listOf("latino", "es", "en", "multi")
    private val SubLangLabels = mapOf("latino" to "Latino", "es" to "Español", "en" to "Inglés", "multi" to "Varios idiomas")
    private val WordRe = Regex("[a-z0-9áéíóúñü]+", RegexOption.IGNORE_CASE)

    /** Subtitle languages a release name announces, best first, plus the text with those mentions blanked. */
    fun scanSubtitleMentions(raw: String): Pair<List<String>, String> {
        val words = WordRe.findAll(raw).map { it.value.lowercase() to it.range }.toList()
        val found = HashSet<String>()
        val used = HashSet<Int>()
        if (Regex("""\bv\.o\.s\.e\b""", RegexOption.IGNORE_CASE).containsMatchIn(raw)) found.add("es")
        var i = 0
        while (i < words.size) {
            val w = words[i].first
            val standalone = SubStandalone[w]
            if (standalone != null) {
                found.add(standalone); used.add(i); i++; continue
            }
            if (w == "multi" && i + 1 < words.size && words[i + 1].first in SubWords) {
                found.add("multi"); used.add(i); used.add(i + 1); i += 2; continue
            }
            if (w !in SubWords) { i++; continue }
            used.add(i)
            val after = mutableListOf<String>()
            var j = i + 1
            while (j < words.size) {
                val t = words[j].first
                val lang = SubLangWords[t]
                if (lang != null) { after.add(lang); used.add(j) } else if (t !in SubConnectors) break
                j++
            }
            var langs: List<String> = after
            if (langs.isEmpty()) {
                val prev = words.getOrNull(i - 1)?.first?.let { SubLangWords[it] }
                langs = when {
                    prev != null -> { used.add(i - 1); listOf(prev) }
                    w.startsWith("subtitulad") -> listOf("es")
                    w == "subbed" -> listOf("en")
                    else -> emptyList()
                }
            }
            if ("latino" in langs) langs = langs.filter { it != "es" }
            found.addAll(langs)
            i++
        }
        val rest = StringBuilder(raw)
        for (idx in used) {
            val r = words[idx].second
            for (k in r) rest.setCharAt(k, ' ')
        }
        return SubOrder.filter { it in found } to rest.toString()
    }

    fun detectSubtitleLangs(raw: String): List<String> = scanSubtitleMentions(raw).first

    /** "Latino · Inglés" for the subtitle chip of a source row; "" when the name says nothing. */
    fun subtitleLangsLabel(s: StreamSource): String = subtitleLangsLabel(s.subLangs)

    /**
     * Subtitle languages shown on one source row, best first: the ones its release name announces
     * (inside the file) plus the external ones (OpenSubtitles/SubDL, usable with any source).
     * Same as `rowSubtitleLangs` on PC.
     */
    fun rowSubtitleLangs(subLangs: List<String>, external: List<String>?): List<String> {
        val all = (subLangs + external.orEmpty()).toSet()
        return listOf("latino", "es", "en", "multi").filter { it in all }
    }

    /**
     * The source exactly as its plugin sent it (name, title/description, file name), one line
     * each, without repeated lines: the "Nombre original" view of the source picker (same as PC).
     */
    fun rawSourceText(s: StreamSource): String =
        "${s.name}\n${s.title}\n${s.filename}".split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString("\n")

    data class DisplayText(val main: String, val details: List<String>)

    /**
     * The plugin's own text arranged to read well in the source picker (same as PC):
     * [DisplayText.main] = the file name (or the first real release line), shown big and never cut;
     * [DisplayText.details] = every other line as sent, short labels joined by " · ".
     */
    fun sourceDisplayText(s: StreamSource): DisplayText {
        val lines = rawSourceText(s).split('\n').filter { it.isNotEmpty() }
        val file = s.filename.trim()
        fun isRelease(l: String) = l.length > 20 && l.take(3).any { it.isLetter() && it.code < 128 }
        val main = file.ifEmpty { lines.firstOrNull { isRelease(it) } ?: lines.firstOrNull().orEmpty() }
        val details = mutableListOf<String>()
        val shortRun = mutableListOf<String>()
        fun flush() {
            if (shortRun.isNotEmpty()) details.add(shortRun.joinToString(" · "))
            shortRun.clear()
        }
        for (l in lines) {
            if (l == main) continue
            if (l.length <= 20) shortRun.add(l) else {
                flush()
                details.add(l)
            }
        }
        flush()
        return DisplayText(main, details)
    }

    /** Same label for a plain list of codes ('latino', 'es', 'en', 'multi'). */
    fun subtitleLangsLabel(langs: List<String>): String = langs.joinToString(" · ") { SubLangLabels[it] ?: it }


    val LangLabels: Map<String, String> = mapOf(
        "latino" to "Latino",
        "castellano" to "Castellano",
        "es" to "Español",
        "en" to "Inglés",
        "pt" to "Portugués",
        "fr" to "Francés",
        "it" to "Italiano",
        "de" to "Alemán",
        "ru" to "Ruso",
        "ja" to "Japonés",
        "ko" to "Coreano",
        "multi" to "Multi",
    )

    private val FlagLangs = listOf(
        "🇲🇽" to "latino", "🇦🇷" to "latino", "🇨🇴" to "latino",
        "🇨🇱" to "latino", "🇵🇪" to "latino", "🇻🇪" to "latino",
        "🇪🇸" to "castellano", "🇬🇧" to "en", "🇺🇸" to "en",
        "🇵🇹" to "pt", "🇧🇷" to "pt", "🇫🇷" to "fr",
        "🇮🇹" to "it", "🇩🇪" to "de", "🇷🇺" to "ru",
        "🇯🇵" to "ja", "🇰🇷" to "ko",
    )
    // Globe emojis are decoration in plugin names ("🌐 1080p"), never a language.

    // Regional indicator pairs; written as code points (surrogate halves never match in java.util.regex).
    private val CountryFlagRe = Regex("""[\x{1F1E6}-\x{1F1FF}]{2}""")
    /** A bare flag list this long lists subtitle tracks too (no release carries that many dubs). */
    private const val MANY_FLAGS = 4
    private val MultiSubMarkRe = Regex("""\b(multi[\s._-]?subs?|m[\s._-]?subs?)\b""", RegexOption.IGNORE_CASE)

    private fun flagLang(flag: String): String = FlagLangs.firstOrNull { it.first == flag }?.second ?: "other"

    data class FlagRoles(val audio: List<String>, val subs: List<String>, val manySubs: Boolean)

    /**
     * Languages announced with flags, split by role (same as `splitFlagLangs` on PC):
     * "🔊 … 🇺🇸🇯🇵" lines are audio, "💬 … 🇪🇸 +26" lines are subtitles; a bare list (Torrentio
     * "🇬🇧 / 🇷🇺 / …") is audio only when short and not next to "Multi Subs", otherwise it names
     * the subtitle tracks and never counts as audio.
     */
    fun splitFlagLangs(text: String): FlagRoles {
        val audio = LinkedHashSet<String>()
        val subs = LinkedHashSet<String>()
        var manySubs = false
        for (line in text.split('\n')) {
            val flags = CountryFlagRe.findAll(line).map { it.value }.toList()
            val more = Regex("""\+\s*\d+""").containsMatchIn(line)
            when {
                "💬" in line -> {
                    flags.forEach { subs.add(flagLang(it)) }
                    if (more || flags.size >= MANY_FLAGS) manySubs = true
                }
                "🔊" in line -> flags.forEach { audio.add(flagLang(it)) }
                flags.isNotEmpty() -> {
                    if (flags.size < MANY_FLAGS && !MultiSubMarkRe.containsMatchIn(line)) {
                        flags.forEach { audio.add(flagLang(it)) }
                    } else {
                        flags.forEach { subs.add(flagLang(it)) }
                        manySubs = true
                    }
                }
            }
        }
        audio.remove("other")
        return FlagRoles(audio.toList(), subs.toList(), manySubs)
    }

    /** Subtitle codes ("latino" | "es" | "en" | "multi") from flag languages. */
    private fun subCodesFromFlags(flagLangs: List<String>, manySubs: Boolean): List<String> {
        val out = LinkedHashSet<String>()
        for (l in flagLangs) {
            when (l) {
                "latino" -> out.add("latino")
                "castellano" -> out.add("es")
                "en" -> out.add("en")
            }
        }
        if (manySubs || flagLangs.any { it != "latino" && it != "castellano" && it != "en" }) out.add("multi")
        return out.toList()
    }

    private val SubsEsRe = Regex("""\b(vose|v\.o\.s\.e|subtitulad[oa]s?|subs?[\s._-]*(esp|spa|español|espanol|latino|lat|es))\b""", RegexOption.IGNORE_CASE)
    private val LatinoRe = Regex("""\b(latino|latina|latam|lat|latinoamerican[oa]|espa[ñn]ol[\s._-]*latino|dual[\s._-]*lat(ino)?)\b""", RegexOption.IGNORE_CASE)
    private val CastellanoRe = Regex("""\b(castellano|castilian|es[-_]es|espa[ñn]ol[\s._-]*(de[\s._-]*)?espa[ñn]a)\b""", RegexOption.IGNORE_CASE)
    private val SpanishRe = Regex("""\b(spanish|espa[ñn]ol|esp|spa)\b""", RegexOption.IGNORE_CASE)
    private val EnglishRe = Regex("""\b(english|eng|ingl[eé]s)\b""", RegexOption.IGNORE_CASE)
    private val MultiRe = Regex("""\b(multi([\s._-]?(audio|lang|language|sub))?|dual([\s._-]?audio)?)\b""", RegexOption.IGNORE_CASE)
    private val CamRe = Regex("""\b((hd)?cam(rip)?|hd-?ts|telesync|tele-?cine|hd-?tc|(dvd|bd)?scr(eener)?|pre-?dvd)\b""", RegexOption.IGNORE_CASE)
    private val Quality4kRe = Regex("""\b(2160p?|4k|uhd)\b""", RegexOption.IGNORE_CASE)
    private val Quality1080Re = Regex("""\b(1080p?|fhd|full[\s._-]?hd)\b""", RegexOption.IGNORE_CASE)
    private val Quality720Re = Regex("""\b(720p?|hdrip)\b""", RegexOption.IGNORE_CASE)
    private val QualitySdRe = Regex("""\b(480p?|360p?|sd|dvdrip|xvid)\b""", RegexOption.IGNORE_CASE)
    private val SeedsRe = Regex("""(?:(?:👤|👥)\s*|seeds?[:\s]+)(\d+)""", RegexOption.IGNORE_CASE)
    private val SizeRe = Regex("""(?:💾\s*|\b)(\d+(?:[.,]\d+)?)\s*(TB|GB|MB)\b""", RegexOption.IGNORE_CASE)
    private val ProviderRe = Regex("""⚙️?\s*([^\n👤💾⚙]+)""")

    private val healthFailures = ConcurrentHashMap<String, Int>()
    private val healthSuccess = ConcurrentHashMap<String, Int>()

    /** Key of ONE source: the torrent file (infoHash + fileIdx) or the stream URL without its token query. */
    fun sourceHealthKey(s: StreamSource): String = when {
        s.infoHash.isNotBlank() && s.url.isBlank() -> "t:${s.infoHash.lowercase(Locale.ROOT)}:${s.fileIdx ?: ""}"
        s.url.isNotBlank() -> "u:${s.url.substringBefore('?').substringBefore('#')}"
        else -> ""
    }

    private fun pluginHealthKey(s: StreamSource): String = s.addonId.ifBlank { s.provider }.let { if (it.isBlank()) "" else "p:$it" }

    private fun bump(key: String, success: Boolean) {
        if (key.isBlank()) return
        if (success) {
            healthSuccess[key] = (healthSuccess[key] ?: 0) + 1
            healthFailures.remove(key)
        } else {
            healthFailures[key] = (healthFailures[key] ?: 0) + 1
        }
    }

    /**
     * Records a playback outcome. A failure sinks THAT source; its plugin only loses a little,
     * so one dead torrent does not drag every other result of the same plugin down.
     */
    fun recordHealth(source: StreamSource, success: Boolean) {
        bump(sourceHealthKey(source), success)
        bump(pluginHealthKey(source), success)
    }

    /** Test hook: forget the session's playback history. */
    fun resetHealth() {
        healthFailures.clear()
        healthSuccess.clear()
    }

    private fun healthScore(s: StreamSource): Double {
        var score = 0.0
        val sk = sourceHealthKey(s)
        if (sk.isNotEmpty()) {
            score -= (healthFailures[sk] ?: 0) * SOURCE_FAIL_PENALTY
            if ((healthSuccess[sk] ?: 0) > 0) score += 40.0
        }
        val pk = pluginHealthKey(s)
        if (pk.isNotEmpty()) {
            score -= minOf(3, healthFailures[pk] ?: 0) * 40.0
            score += ((healthSuccess[pk] ?: 0) * 15.0).coerceAtMost(60.0)
        }
        return score
    }

    private const val SOURCE_FAIL_PENALTY = 400.0

    // ---- Bitrate vs connection (same rules as the PC `sourceRanker.ts`) ----

    /** Assumed connection when the app has not measured one yet (Mbit/s). */
    private const val DEFAULT_BUDGET_MBPS = 20.0
    /** Never larger than one language step (140), so a heavy file in a better language still wins. */
    private const val MAX_BITRATE_PENALTY = 130.0

    /** Runtime in minutes from TMDB/Cinemeta labels ("129 min", "2h 9min", "129"); 0 = unknown. */
    fun parseRuntimeMinutes(label: String?): Int {
        val s = label.orEmpty().lowercase(Locale.ROOT)
        val h = Regex("""(\d+)\s*h""").find(s)?.groupValues?.get(1)?.toIntOrNull()
        val m = Regex("""(\d+)\s*m""").find(s)?.groupValues?.get(1)?.toIntOrNull()
        if (h != null || m != null) return (h ?: 0) * 60 + (m ?: 0)
        return Regex("""^\s*(\d+)""").find(s)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 0
    }

    /** Runtime of what is being played: the episode's TMDB runtime, else the title's duration label. */
    fun runtimeMinutesOf(item: MediaItem?, episode: Episode?): Int =
        if (episode != null) episode.runtimeMin.coerceAtLeast(0) else parseRuntimeMinutes(item?.duration)

    /** Average video bitrate a file needs (Mbit/s); 0 when size is unknown. */
    fun estimatedBitrateMbps(sizeBytes: Long, runtimeMin: Int, isEpisode: Boolean): Double {
        if (sizeBytes <= 0L) return 0.0
        val minutes = if (runtimeMin > 0) runtimeMin else if (isEpisode) 45 else 120
        return sizeBytes * 8.0 / (minutes * 60.0) / 1_000_000.0
    }

    /**
     * Mbit/s the connection can sustain for playback (80 % of the measured speed). The
     * link speed is the Wi-Fi/Ethernet link, not the internet, so it is never trusted here.
     */
    fun bitrateBudgetMbps(env: PlaybackEnv): Double =
        if (env.measuredMbps > 0.0) env.measuredMbps * 0.8 else DEFAULT_BUDGET_MBPS

    /** Penalty for a torrent heavier than the connection can stream without stalls. */
    fun bitratePenalty(bitrateMbps: Double, budgetMbps: Double): Double {
        if (bitrateMbps <= 0.0 || budgetMbps <= 0.0 || bitrateMbps <= budgetMbps) return 0.0
        return ((bitrateMbps / budgetMbps - 1.0) * 120.0).coerceAtMost(MAX_BITRATE_PENALTY)
    }

    fun enrich(raw: StreamSource): StreamSource {
        val combined = "${raw.name}\n${raw.title}\n${raw.filename}"
        val text = combined.replace(Regex("[\\[\\]()]"), " ")
        // Subtitle mentions never count as audio languages ("Sub Latino" is not Latino audio).
        val (nameSubLangs, textNoSubs) = scanSubtitleMentions(text)
        val flagRoles = splitFlagLangs(combined)
        val subSet = (nameSubLangs + subCodesFromFlags(flagRoles.subs, flagRoles.manySubs)).toMutableSet()
        // "Varios idiomas" only when no wanted language is known.
        if ("latino" in subSet || "es" in subSet || "en" in subSet) subSet.remove("multi")
        val subLangs = SubOrder.filter { it in subSet }
        var subsEs = "latino" in subLangs || "es" in subLangs
        val audioText = SubsEsRe.replace(textNoSubs) {
            subsEs = true
            " "
        }

        val langs = mutableListOf<String>()
        fun addLang(l: String) {
            if (l !in langs) langs.add(l)
        }
        flagRoles.audio.forEach { addLang(it) }
        if (LatinoRe.containsMatchIn(audioText)) addLang("latino")
        if (CastellanoRe.containsMatchIn(audioText)) addLang("castellano")
        if ("latino" !in langs && "castellano" !in langs && SpanishRe.containsMatchIn(audioText)) addLang("es")
        if (EnglishRe.containsMatchIn(audioText)) addLang("en")
        if (Regex("""\b(portugu[eê]s|portuguese|dublado)\b""", RegexOption.IGNORE_CASE).containsMatchIn(audioText)) addLang("pt")
        if (Regex("""\b(french|fran[cç]ais|vff|truefrench)\b""", RegexOption.IGNORE_CASE).containsMatchIn(audioText)) addLang("fr")
        if (Regex("""\b(italian|ita)\b""", RegexOption.IGNORE_CASE).containsMatchIn(audioText)) addLang("it")
        if (Regex("""\b(german|deutsch|ger)\b""", RegexOption.IGNORE_CASE).containsMatchIn(audioText)) addLang("de")
        if (Regex("""\b(russian|rus)\b""", RegexOption.IGNORE_CASE).containsMatchIn(audioText)) addLang("ru")
        if (Regex("""\b(japanese|jap|jpn|japon[eé]s)\b""", RegexOption.IGNORE_CASE).containsMatchIn(audioText)) addLang("ja")

        val multi = MultiRe.containsMatchIn(audioText)
        if (multi && "en" !in langs) addLang("en")
        val cleanLangs = langs.filter { it != "multi" }

        val quality = when {
            raw.quality != "unknown" -> raw.quality
            Quality4kRe.containsMatchIn(text) -> "4K"
            Quality1080Re.containsMatchIn(text) -> "1080p"
            Quality720Re.containsMatchIn(text) -> "720p"
            QualitySdRe.containsMatchIn(text) -> "SD"
            else -> "unknown"
        }

        val seeds = if (raw.seeders > 0) raw.seeders else SeedsRe.find(combined)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val sizeBytes = if (raw.sizeBytes > 0L) raw.sizeBytes else parseSizeBytes(combined)
        val provider = raw.provider.ifBlank { ProviderRe.find(raw.title)?.groupValues?.get(1)?.trim()?.take(40).orEmpty() }

        val isCam = CamRe.containsMatchIn(text) || Regex("""(^|[\s.\-])TS($|[\s.\-])""").containsMatchIn(combined.replace(Regex("""\.ts$""", RegexOption.IGNORE_CASE), ""))
        val isHdr = Regex("""\b(hdr(10)?\+?|dv|dovi|dolby[\s._-]?vision)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val isHevc = Regex("""\b(x\.?265|h\.?265|hevc)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val isTenBit = Regex("""\b10[\s._-]?bits?\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val isRemux = Regex("""\bremux\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val isDts = Regex("""\bdts([\s._-]?(hd|ma|x|es))*\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val isTrueHd = Regex("""\btrue[\s._-]?hd\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val isEac3 = Regex("""\b(e-?ac-?3|ddp|dd\+)([\s._-]?[257]\.[01])?\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val isAtmos = Regex("""\batmos\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val isAv1 = Regex("""\bav1\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val is3d = Regex("""\b(3d|h-?sbs|half-?sbs|h-?ou)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val isMp4 = Regex("""\.(mp4|m4v)\b""", RegexOption.IGNORE_CASE).containsMatchIn("${raw.filename} ${raw.title}")

        return raw.copy(
            quality = quality,
            sizeBytes = sizeBytes,
            seeders = seeds,
            langs = cleanLangs,
            isOriginal = cleanLangs.isEmpty(),
            isMulti = multi,
            hasSubsEs = subsEs,
            subLangs = subLangs,
            isCam = isCam,
            isHevc = isHevc,
            isTenBit = isTenBit,
            isHdr = isHdr,
            isRemux = isRemux,
            isDts = isDts,
            isTrueHd = isTrueHd,
            isEac3 = isEac3,
            isAtmos = isAtmos,
            isAv1 = isAv1,
            is3d = is3d,
            isMp4 = isMp4,
            provider = provider,
        )
    }

    fun rank(
        sources: List<StreamSource>,
        prefs: SourcePrefs,
        caps: DeviceMediaCaps,
        isEpisode: Boolean = false,
        isLowMemory: Boolean = false,
        env: PlaybackEnv = PlaybackProfile.current,
        /** TMDB runtime of the movie/episode (0 = unknown: 120 min movie, 45 min episode). */
        runtimeMin: Int = 0,
        /** Optional content category for adaptive per-category routing bonuses. */
        category: SourceIntelligence.ContentCategory? = null,
    ): List<StreamSource> {
        val target = effectiveTarget(prefs, env)
        val budgetMbps = bitrateBudgetMbps(env)
        val enriched = sources.map(::enrich)
        // 4K is disabled by default: drop every 4K/2160p source before ranking or fallback.
        val allowed = if (prefs.allow4k) enriched else enriched.filter { it.quality != "4K" }
        if (allowed.isEmpty()) return emptyList()
        // Quality gate: no dead / CAM / duplicate torrents. If that would leave nothing at all,
        // the best few of the dropped torrents are still offered instead of an empty list.
        val split = splitTorrentQuality(allowed)
        val healthy = split.kept.ifEmpty { split.dropped }
        val filtered = healthy.filter { s ->
            if (s.is3d) return@filter false
            if (s.quality in prefs.exclude) return@filter false
            if ("CAM" in prefs.exclude && s.isCam) return@filter false
            if (s.isTorrent && prefs.minSeeds > 0 && s.seeders < prefs.minSeeds) return@filter false
            val maxGb = if (isEpisode) prefs.maxEpisodeGb else prefs.maxMovieGb
            if (maxGb > 0.0 && s.sizeBytes > 0L && s.sizeBytes > (maxGb * 1_073_741_824.0).toLong()) {
                return@filter false
            }
            true
        }
        val pool = filtered.ifEmpty { healthy }
        val scored = pool
            .map { s ->
                var score = scoreSource(s, prefs, caps, isLowMemory, target)
                // Torrent heavier than the connection: it would stall while playing.
                if (!s.isDirect) score -= bitratePenalty(estimatedBitrateMbps(s.sizeBytes, runtimeMin, isEpisode), budgetMbps)
                if (category != null) score += SourceIntelligence.intelligenceScoreBonus(s.addonId, category)

                // Preferred providers: Xuper TV is #1 when installed (beats 1080p vs 720p gap), then FuentesTV / AnimesTV;
                // Torrents: Torrentio #1, then Peerflix ES #2. Language tier still dominates.
                val addonPref = (s.addonId.ifBlank { s.addonName }).lowercase()
                if (s.isDirect) {
                    when {
                        "xuper" in addonPref -> score += 350.0
                        category == SourceIntelligence.ContentCategory.ANIME && ("animestv" in addonPref || "anime" in addonPref) -> score += 200.0
                        "fuentestv" in addonPref -> score += 200.0
                    }
                } else {
                    when {
                        "torrentio" in addonPref -> score += 120.0
                        "peerflix" in addonPref -> score += 60.0
                    }
                }
                s.copy(score = score)
            }
            .sortedByDescending { it.score }
        val ranked = promoteDirectSources(scored)
        return if (split.kept.isNotEmpty()) capRankedSources(ranked, prefs) else ranked.take(FALLBACK_TORRENTS)
    }

    /** Max sources kept after ranking so multi-plugin searches stay fast and lean on TV and PC. */
    const val MAX_RANKED_SOURCES = 18
    /** Guaranteed top torrents preserved per active torrent provider so no single addon crowds out the rest. */
    const val MIN_TORRENTS_PER_PROVIDER = 3

    /**
     * Caps a ranked list to [maxTotal] while guaranteeing:
     * 1. At least the top 3 torrents from every active torrent provider (and top 2 per direct provider),
     * 2. Balanced representation for the main useful languages (Latino, Castellano/Español, Inglés,
     *    and Japonés/Original for anime),
     * preserving the exact ranked order.
     */
    fun capRankedSources(
        ranked: List<StreamSource>,
        prefs: SourcePrefs,
        maxTotal: Int = MAX_RANKED_SOURCES,
    ): List<StreamSource> {
        if (ranked.size <= maxTotal) return ranked
        val picked = BooleanArray(ranked.size)
        var pickedCount = 0

        // 1. Guarantee fair representation per provider.
        val torrentPerAddon = HashMap<String, Int>()
        val directPerAddon = HashMap<String, Int>()
        for (i in ranked.indices) {
            if (pickedCount >= maxTotal) break
            val s = ranked[i]
            val addonKey = s.addonId.ifBlank { s.addonName.ifBlank { "unknown" } }
            if (!s.isDirect) {
                val count = torrentPerAddon[addonKey] ?: 0
                if (count < MIN_TORRENTS_PER_PROVIDER) {
                    picked[i] = true
                    pickedCount++
                    torrentPerAddon[addonKey] = count + 1
                }
            } else {
                val count = directPerAddon[addonKey] ?: 0
                if (count < 2) {
                    picked[i] = true
                    pickedCount++
                    directPerAddon[addonKey] = count + 1
                }
            }
        }

        fun takeMatching(limit: Int, pred: (StreamSource) -> Boolean) {
            var n = 0
            for (i in ranked.indices) {
                if (n >= limit || pickedCount >= maxTotal) break
                if (!picked[i] && pred(ranked[i])) {
                    picked[i] = true
                    pickedCount++
                    n++
                }
            }
        }
        // 2. Reserve slots per language so a flood of English torrents never hides Latino/Spanish/Japanese.
        takeMatching(12) { "latino" in it.langs }
        takeMatching(6) { "castellano" in it.langs || "es" in it.langs }
        if (prefs.anime) {
            takeMatching(8) { "ja" in it.langs || it.isOriginal }
        } else {
            takeMatching(8) { "en" in it.langs || it.isOriginal }
        }
        // 3. Fill remaining slots with the highest-ranked sources overall.
        for (i in ranked.indices) {
            if (pickedCount >= maxTotal) break
            if (!picked[i]) {
                picked[i] = true
                pickedCount++
            }
        }
        return ranked.filterIndexed { i, _ -> picked[i] }
    }

    data class SourcePickerFilters(
        val lang: String = "all",        // all | latino | castellano | original | multi
        val type: String = "all",        // all | direct | torrent
        val quality: String = "all",     // all | 4K | 1080p | light
        val sort: String = "recommended",// recommended | fastest | quality | lightest
        val provider: String = "",       // "" = all providers
    ) {
        val isActive: Boolean
            get() = lang != "all" || type != "all" || quality != "all" || sort != "recommended" || provider.isNotEmpty()
    }

    private fun qualityRankOrder(q: String): Int = when (q) {
        "4K" -> 4
        "1080p" -> 3
        "720p" -> 2
        "SD" -> 1
        else -> 2
    }

    /** Applies the 5 interactive "Buscar fuentes" filters and sort mode (1:1 mirror of desktop). */
    fun applySourcePickerFilters(
        sources: List<StreamSource>,
        filters: SourcePickerFilters,
        isEpisode: Boolean = false,
    ): List<StreamSource> {
        val lightMaxBytes = if (isEpisode) 900L * 1_048_576L else 2_600L * 1_048_576L
        val filtered = sources.filter { s ->
            if (filters.type == "direct" && !s.isDirect) return@filter false
            if (filters.type == "torrent" && s.isDirect) return@filter false
            if (filters.provider.isNotEmpty() && s.addonId != filters.provider && s.addonName != filters.provider) {
                return@filter false
            }
            when (filters.lang) {
                "latino" -> if ("latino" !in s.langs) return@filter false
                "castellano" -> if ("castellano" !in s.langs && "es" !in s.langs) return@filter false
                "original" -> if ("en" !in s.langs && "ja" !in s.langs && !s.isOriginal) return@filter false
                "multi" -> if (s.langs.size < 2 && !s.isMulti) return@filter false
            }
            when (filters.quality) {
                "4K" -> if (s.quality != "4K") return@filter false
                "1080p" -> if (s.quality != "1080p") return@filter false
                "light" -> {
                    val isSmallQuality = s.quality == "720p" || s.quality == "SD" || (s.isDirect && s.quality == "unknown")
                    val isLightFile = !s.isDirect && s.sizeBytes > 0L && s.sizeBytes <= lightMaxBytes
                    if (!isSmallQuality && !isLightFile) return@filter false
                }
            }
            true
        }
        return when (filters.sort) {
            "fastest" -> filtered.sortedWith(
                compareByDescending<StreamSource> { if (it.isDirect) 1 else 0 }
                    .thenByDescending { if (!it.isDirect) it.seeders else 0 }
                    .thenByDescending { it.score },
            )
            "quality" -> filtered.sortedWith(
                compareByDescending<StreamSource> { qualityRankOrder(it.quality) }
                    .thenByDescending { if (it.isHdr) 1 else 0 }
                    .thenByDescending { it.score },
            )
            "lightest" -> filtered.sortedWith(
                compareBy<StreamSource> { if (it.isDirect) 0 else 1 }
                    .thenBy { if (it.sizeBytes > 0L) it.sizeBytes else Long.MAX_VALUE }
                    .thenByDescending { it.score },
            )
            else -> filtered
        }
    }

    /** Torrents with fewer known seeders than this are never listed (dead or near-dead swarms). */
    const val MIN_TORRENT_SEEDERS = 5
    private val SpanishTorrentAudio = setOf("latino", "castellano", "es")
    /** How many dropped torrents are still offered when nothing else exists. */
    private const val FALLBACK_TORRENTS = 5

    // Bad release tags. Short ones only count in upper case ("CAM", "TS") so titles such as
    // "Cam (2018)" or words containing "ts" are not caught; long ones match in any case.
    private val BadReleaseUpper = setOf("CAM", "TS", "TC", "SCR")
    private val BadReleaseAnyCase = setOf(
        "hdcam", "camrip", "hdcamrip", "hqcam", "telesync", "telecine", "hdts", "hdtc", "tsrip", "hdtsrip",
        "screener", "dvdscr", "bdscr", "dvdscreener", "predvd", "predvdrip",
    )
    private val BadReleaseJoinedRe = Regex(
        """\b(hd[\s._-]?(ts|tc|cam)|(dvd|bd)[\s._-]?scr(eener)?|pre[\s._-]?dvd(rip)?|tele[\s._-]?(sync|cine))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val TokenSplitRe = Regex("[^A-Za-z0-9]+")
    private val FileExtRe = Regex("""\.[a-z0-9]{2,4}$""", RegexOption.IGNORE_CASE)

    private fun isTorrentSource(s: StreamSource): Boolean = s.isTorrent && !s.isJsPlugin

    /** True when the release name says CAM / TS / TC / screener (whole tokens only). */
    fun isBadRelease(s: StreamSource): Boolean {
        // The file extension is not a release tag (".ts" is MPEG-TS).
        val text = "${s.name}\n${s.title}\n${s.filename.replace(FileExtRe, "")}"
        if (BadReleaseJoinedRe.containsMatchIn(text)) return true
        return text.split(TokenSplitRe).any { tok ->
            tok.isNotEmpty() && (tok in BadReleaseUpper || tok.lowercase(Locale.ROOT) in BadReleaseAnyCase)
        }
    }

    /** Seeders are "known" when the plugin reported them (a number > 0 or a "👤 N" tag). */
    fun seedersKnown(s: StreamSource): Boolean =
        s.seeders > 0 || SeedsRe.containsMatchIn("${s.name}\n${s.title}\n${s.filename}")

    data class TorrentSplit(val kept: List<StreamSource>, val dropped: List<StreamSource>)

    /**
     * Splits sources into the ones worth listing and the dropped torrents:
     * - a torrent with known seeders below [MIN_TORRENT_SEEDERS] (0 included) is dropped;
     * - a CAM / TS / TC / screener torrent is dropped;
     * - the same infoHash is listed once (the copy with the most seeders).
     * Direct (HTTP/HLS) sources are never dropped. Order is preserved.
     */
    fun splitTorrentQuality(sources: List<StreamSource>): TorrentSplit {
        val bestByHash = HashMap<String, StreamSource>()
        for (s in sources) {
            if (!isTorrentSource(s)) continue
            val key = s.infoHash.lowercase(Locale.ROOT)
            val cur = bestByHash[key]
            if (cur == null || s.seeders > cur.seeders) bestByHash[key] = s
        }
        val kept = ArrayList<StreamSource>(sources.size)
        val dropped = ArrayList<StreamSource>()
        for (s in sources) {
            if (!isTorrentSource(s)) {
                kept.add(s)
                continue
            }
            if (bestByHash[s.infoHash.lowercase(Locale.ROOT)] !== s) continue
            // Spanish audio is scarce on torrents (The Office: one Latino release, 3 seeders, plays at
            // ~1 MB/s), so it only needs a live seeder; everything else needs MIN_TORRENT_SEEDERS.
            val minSeeds = if (s.langs.any { it in SpanishTorrentAudio }) 1 else MIN_TORRENT_SEEDERS
            val deadSwarm = seedersKnown(s) && s.seeders < minSeeds
            if (deadSwarm || isBadRelease(s)) dropped.add(s) else kept.add(s)
        }
        return TorrentSplit(kept, dropped)
    }

    // ---- Picker display helpers (same wording as desktop `sourceRanker.ts`) ----

    /** Short quality badge: 4K / 1080p / 720p / SD, or "Auto" for adaptive / untagged streams. */
    fun qualityLabel(s: StreamSource): String = when (s.quality) {
        "4K", "1080p", "720p", "SD" -> s.quality
        else -> "Auto"
    }

    private val LangOrder = listOf("latino", "castellano", "es", "en", "pt", "fr", "it", "de", "ru", "ja", "ko")

    /** Audio language in plain Spanish: "Latino", "Latino + Inglés", "Subtitulado", "Idioma original". */
    /** Audio language in plain Spanish ("Latino", "Inglés + Japonés", "Idioma original"); subtitles go in the row chip. */
    fun plainLanguageLabel(s: StreamSource): String {
        val labels = LangOrder.filter { it in s.langs }.mapNotNull { LangLabels[it] }
        if (labels.isEmpty()) return "Idioma original"
        return labels.take(2).joinToString(" + ")
    }

    /** "Directo" (HTTP/HLS, starts at once) or "Torrent". */
    fun typeLabel(s: StreamSource): String = if (s.isDirect) "Directo" else "Torrent"

    /** The one short secondary line of a picker row: plugin name plus HDR / Dolby Atmos. */
    fun sourceDetailLine(s: StreamSource): String = buildList {
        add(s.addonName.ifBlank { "Fuente" })
        if (s.isHdr) add("HDR")
        if (s.isAtmos) add("Dolby Atmos")
    }.joinToString(" · ")

    data class PickerOption(val value: String, val label: String, val count: Int)
    data class PickerOptions(val quality: List<PickerOption>, val lang: List<PickerOption>, val type: List<PickerOption>)

    private val QualityFilters = listOf("4K" to "4K", "1080p" to "1080p", "720p" to "720p", "SD" to "SD", "unknown" to "Auto")
    private val LangFilters = listOf(
        "latino" to "Latino", "castellano" to "Castellano", "es" to "Español", "en" to "Inglés", "subs" to "Subtitulado",
        "pt" to "Portugués", "fr" to "Francés", "it" to "Italiano", "de" to "Alemán", "ru" to "Ruso", "ja" to "Japonés", "ko" to "Coreano",
    )

    fun matchesQualityFilter(s: StreamSource, value: String): Boolean =
        value == "all" || s.quality == value || (value == "unknown" && qualityLabel(s) == "Auto")

    fun matchesLangFilter(s: StreamSource, value: String): Boolean = when (value) {
        "all" -> true
        "subs" -> s.hasSubsEs
        else -> hasLang(s, value)
    }

    fun matchesTypeFilter(s: StreamSource, value: String): Boolean = when (value) {
        "direct" -> s.isDirect
        "torrent" -> !s.isDirect
        else -> true
    }

    /** Dropdown options for the picker: "all" first, then only the values present in [sources]. */
    fun pickerFilterOptions(sources: List<StreamSource>): PickerOptions {
        fun opts(allLabel: String, pairs: List<Pair<String, String>>, match: (StreamSource, String) -> Boolean) =
            listOf(PickerOption("all", allLabel, sources.size)) +
                pairs.map { (value, label) -> PickerOption(value, label, sources.count { match(it, value) }) }
                    .filter { it.count > 0 }
        return PickerOptions(
            quality = opts("Todas", QualityFilters, ::matchesQualityFilter),
            lang = opts("Todos", LangFilters, ::matchesLangFilter),
            type = opts("Todas", listOf("direct" to "Directas", "torrent" to "Torrents"), ::matchesTypeFilter),
        )
    }

    /**
     * Language tier of a source for the viewer: 0 = first preferred language, 1 = second...,
     * then generic Spanish, Spanish subtitles, original audio and anything else.
     */
    fun langTier(s: StreamSource, prefs: SourcePrefs): Int {
        if (prefs.anime) return animeLangRank(s, prefs.langs.firstOrNull() ?: "latino")
        prefs.langs.forEachIndexed { idx, lang -> if (hasLang(s, lang)) return idx }
        val n = prefs.langs.size
        return when {
            ("latino" in prefs.langs || "castellano" in prefs.langs) && "es" in s.langs -> n
            s.hasSubsEs -> n + 1
            s.isOriginal -> n + 2
            else -> n + 3
        }
    }

    private fun isUnplayable(s: StreamSource, caps: DeviceMediaCaps): Boolean =
        (s.isHevc && !caps.hevc) || (s.isAv1 && !caps.av1)

    /**
     * Direct HTTP/HLS streams start instantly (no peers, no piece cache, no disk), so they always
     * go before torrents on all devices. Relative order is preserved within each group.
     */
    internal fun promoteDirectSources(scored: List<StreamSource>): List<StreamSource> {
        val directs = ArrayList<StreamSource>(scored.size)
        val torrents = ArrayList<StreamSource>(scored.size)
        for (s in scored) {
            if (s.isDirect) directs.add(s) else torrents.add(s)
        }
        if (directs.isEmpty() || torrents.isEmpty()) return scored
        directs.addAll(torrents)
        return directs
    }

    /** Grace window for slow kino JS plugins once Stremio/torrent results are already in. */
    fun directWaitMs(isLowMemory: Boolean): Long = if (isLowMemory) 22_000L else 10_000L

    /**
     * Auto-play decision while sources are still arriving (player loading screen).
     * - Everything answered → pick now.
     * - The current best is a direct stream in the viewer's first language → nothing will beat it.
     * - Torrents (or other results) are in but JS plugins are slow → wait [directWaitMs], then pick.
     * - Nothing yet → keep waiting until [maxWaitMs].
     */
    fun autoPickReady(
        ranked: List<StreamSource>,
        allDone: Boolean,
        prefs: SourcePrefs,
        msSinceFirstResult: Long,
        msTotal: Long,
        isLowMemory: Boolean,
        maxWaitMs: Long = 70_000L,
        waitForXuper: Boolean = false,
    ): Boolean {
        if (allDone) return true
        if (msTotal >= maxWaitMs) return true
        val top = ranked.firstOrNull() ?: return false
        val topIsXuper = "xuper" in "${top.addonId} ${top.addonName}".lowercase()
        if (waitForXuper && !topIsXuper && msTotal < 5_500L) return false
        if (top.isDirect && !top.isCam && langTier(top, prefs) == 0) return true
        return msSinceFirstResult >= directWaitMs(isLowMemory)
    }

    /** Quality points per target: the target wins, the next lower one follows, 4K is never an accident. */
    private val QualityPoints: Map<String, Map<String, Double>> = mapOf(
        "4K" to mapOf("4K" to 330.0, "1080p" to 300.0, "720p" to 230.0, "SD" to 90.0),
        "1080p" to mapOf("4K" to 190.0, "1080p" to 320.0, "720p" to 265.0, "SD" to 90.0),
        "720p" to mapOf("4K" to 110.0, "1080p" to 250.0, "720p" to 320.0, "SD" to 120.0),
        "SD" to mapOf("4K" to 60.0, "1080p" to 160.0, "720p" to 250.0, "SD" to 320.0),
    )

    /** The viewer's quality, or the device/network rule ([PlaybackProfile.autoTarget]) when "auto". */
    fun effectiveTarget(prefs: SourcePrefs, env: PlaybackEnv = PlaybackProfile.current): String =
        when (prefs.quality) {
            "4K" -> if (prefs.allow4k) "4K" else "1080p"
            "1080p", "720p", "SD" -> prefs.quality
            else -> PlaybackProfile.autoTarget(env)
        }

    private fun scoreSource(
        s: StreamSource,
        prefs: SourcePrefs,
        caps: DeviceMediaCaps,
        isLowMemory: Boolean,
        targetQuality: String,
    ): Double {
        var score = 0.0

        // 1. Language: decisive tier gap so a working source in the preferred language
        // (Latino by default) always beats higher-seeder sources in other languages.
        val primaryLang = prefs.langs.firstOrNull() ?: "latino"
        var langMatched = prefs.anime
        if (prefs.anime) score += AnimeLangPoints[animeLangRank(s, primaryLang)]
        prefs.langs.forEachIndexed { idx, prefLang ->
            if (!langMatched && hasLang(s, prefLang)) {
                score += (2200.0 - idx * 700.0).coerceAtLeast(400.0)
                langMatched = true
                return@forEachIndexed
            }
        }
        if (!langMatched) {
            if (("latino" in prefs.langs || "castellano" in prefs.langs) && "es" in s.langs) {
                score += 1350.0
            } else if (s.hasSubsEs) {
                score += 320.0
            } else if (s.isOriginal) {
                score += 160.0
            }
        }

        // 2. CAM penalty (only chosen when nothing better exists)
        if (s.isCam) score -= 1100.0

        // 3. Quality vs target (auto: 1080p on a capable device + fast network, else 720p)
        val isAuto = prefs.quality !in QualityPoints
        score += QualityPoints[targetQuality]?.get(s.quality)
            // Direct HLS without a quality tag is an adaptive ladder: it plays at the target.
            ?: if (s.isDirect) (QualityPoints[targetQuality]?.get(targetQuality) ?: 320.0) - 40.0
            else if (targetQuality == "720p") 140.0 else 130.0
        // 4K on a screen/decoder that cannot show it is wasted bandwidth and RAM.
        if (s.quality == "4K" && (!caps.uhd || isLowMemory) && isAuto) score -= 120.0
        // Auto never leans on 10-bit/HDR the decoder cannot handle.
        if (isAuto && s.isTenBit && !caps.hevc10) score -= 150.0

        // 4. Direct HTTP/HLS bonus on low-RAM TVs (instant start, zero peer wait)
        if (s.isDirect) {
            score += if (isLowMemory) 170.0 else 95.0
        } else if (s.isTorrent) {
            if (s.seeders <= 0) {
                score -= 350.0
            } else {
                score += (ln(s.seeders.toDouble() + 1.0) * 42.0).coerceAtMost(210.0)
            }
        }

        // 5. Device codec & hardware compatibility (penalize unplayable codecs on Fire TV)
        if (s.isHevc && !caps.hevc) score -= 500.0
        if ((s.isTenBit || s.isHdr) && !caps.hevc10 && s.isHevc) score -= 240.0
        if (s.isAv1 && !caps.av1) score -= 450.0
        if (s.isDts && !caps.dts) score -= 220.0
        if (s.isTrueHd && !caps.truehd) score -= 220.0
        if (s.isHdr && caps.hdr) score += 35.0
        if (s.isAtmos && caps.atmos) score += 30.0
        if (s.isMp4) score += 20.0

        // 6. Reasonable file size (avoid massive 60 GB remuxes on 1 GB Fire TV)
        if (s.sizeBytes > 0L) {
            val gb = s.sizeBytes / 1_073_741_824.0
            if (isLowMemory && gb > 12.0) score -= (gb - 12.0) * 20.0
            if (s.isRemux && isLowMemory) score -= 180.0
        }
        // A remux is overkill for "auto" on any device (huge, lossless audio).
        if (isAuto && s.isRemux && !s.isDirect) score -= 80.0

        // 7. Playback history: per source, plus a little per plugin
        score += healthScore(s)

        return score
    }

    /** Selects up to `maxAlts` compatible torrent alternatives for parallel racing in `opentv-core`. */
    /**
     * A race alternative must sound and read like the chosen source (same as PC): same audio
     * (original stays original, never a dub) and, when the chosen one carries subtitles, at least
     * one of them. Otherwise a faster torrent without the promised subtitles could win the race.
     */
    private fun sameRaceLanguage(chosen: StreamSource, alt: StreamSource): Boolean {
        val audioOk = if (chosen.langs.isEmpty()) alt.langs.isEmpty() else alt.langs.any { it in chosen.langs }
        if (!audioOk) return false
        val wanted = chosen.subLangs.filter { it != "multi" }
        if (wanted.isEmpty()) return true
        return alt.subLangs.any { it in wanted }
    }

    fun torrentRaceAlternatives(
        chosen: StreamSource,
        ranked: List<StreamSource>,
        maxAlts: Int,
    ): List<StreamSource> {
        if (!chosen.isTorrent || maxAlts <= 0) return emptyList()
        val chosenHash = chosen.infoHash.lowercase(Locale.ROOT)
        return ranked.asSequence()
            .filter { it.isTorrent }
            .filter { it.infoHash.lowercase(Locale.ROOT) != chosenHash }
            .filter { !it.isCam || chosen.isCam }
            .filter { it.seeders > 0 }
            .filter { alt -> sameRaceLanguage(chosen, alt) }
            .take(maxAlts)
            .toList()
    }

    /** Anime title: anime section, anime type or an old `kitsu:` id (same as PC `isAnimeTitle`). */
    fun isAnimeTitle(item: MediaItem?): Boolean =
        item != null && (item.isAnime || item.type == "anime" || item.id.startsWith("kitsu:"))

    /** Source prefs for one title: anime titles rank by [animeLangRank] instead of the audio list. */
    fun forTitle(prefs: SourcePrefs, item: MediaItem?): SourcePrefs =
        if (isAnimeTitle(item)) prefs.copy(anime = true) else prefs

    /**
     * Anime language order (same as PC):
     * - When the user picked "Original" as primary source language, original + Spanish subs wins,
     *   then English subs, then Latino dub.
     * - Otherwise (default: Latino, or Castellano/English), the user's preferred audio language
     *   always comes FIRST, falling back to original + Spanish subs if no dub exists.
     */
    fun animeLangRank(s: StreamSource, primaryLang: String = "latino"): Int {
        val original = s.isOriginal || "ja" in s.langs
        if (primaryLang == "original") {
            return when {
                original && ("latino" in s.subLangs || "es" in s.subLangs) -> 0
                original && "en" in s.subLangs -> 1
                "latino" in s.langs -> 2
                "castellano" in s.langs || "es" in s.langs -> 3
                original -> 4
                else -> 5
            }
        }
        val hasPrimary = when (primaryLang) {
            "en" -> "en" in s.langs
            "castellano" -> "castellano" in s.langs || "es" in s.langs
            else -> primaryLang in s.langs
        }
        return when {
            hasPrimary -> 0
            original && ("latino" in s.subLangs || "es" in s.subLangs) -> 1
            original && "en" in s.subLangs -> 2
            "latino" in s.langs || "castellano" in s.langs || "es" in s.langs -> 3
            original -> 4
            else -> 5
        }
    }

    private val AnimeLangPoints = doubleArrayOf(2200.0, 1500.0, 1150.0, 950.0, 650.0, 150.0)

    fun hasLang(src: StreamSource, lang: String): Boolean {
        if (lang == "original") return src.isOriginal || "ja" in src.langs || src.langs.isEmpty()
        if (lang == "en") return "en" in src.langs || src.isOriginal
        return lang in src.langs
    }

    fun languageSummary(src: StreamSource): String {
        val parts = mutableListOf<String>()
        src.langs.forEach { LangLabels[it]?.let(parts::add) }
        if (src.isMulti && parts.size < 2) parts.add("Multi")
        if (src.hasSubsEs) parts.add("Subs ES")
        return parts.joinToString(" · ")
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val gb = bytes / 1_073_741_824.0
        return if (gb >= 1.0) String.format(Locale("es"), "%.2f GB", gb)
        else String.format(Locale("es"), "%d MB", (bytes / 1_048_576L).coerceAtLeast(1L))
    }

    private fun parseSizeBytes(text: String): Long {
        val m = SizeRe.find(text) ?: return 0L
        val num = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return 0L
        return when (m.groupValues[2].uppercase(Locale.ROOT)) {
            "TB" -> (num * 1_099_511_627_776.0).toLong()
            "GB" -> (num * 1_073_741_824.0).toLong()
            "MB" -> (num * 1_048_576.0).toLong()
            else -> 0L
        }
    }
}
