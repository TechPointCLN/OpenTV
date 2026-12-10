package com.techpoint.opentv.core.addons

import com.techpoint.opentv.core.model.ExternalSubtitle
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

/**
 * Order of the external subtitles in the player (embedded tracks are always listed before them):
 * local file, the best release/FPS match, then OpenSubtitles / The Subtitle Database.
 * At most 3 Latin-American Spanish, 3 Spanish and 3 English entries are kept.
 */
object SubtitleOrder {
    const val SOURCE_LOCAL = "Archivo local"
    const val SOURCE_SUBDL = "SubDL"
    const val SOURCE_SUBTITLECAT = "SubtitleCat"

    /** Max entries kept per language (Latin Spanish, Spanish, English). */
    const val PER_LANGUAGE = 3

    private val LATAM_REGIONS = setOf(
        "419", "mx", "la", "lat", "latam", "us", "ar", "co", "cl", "pe", "ve", "ec", "gt", "cu", "bo",
        "do", "hn", "py", "sv", "ni", "cr", "pa", "uy", "pr",
    )

    fun sourceRank(source: String): Int {
        val s = source.lowercase(Locale.ROOT)
        return when {
            source == SOURCE_LOCAL -> 0
            "opensubtitles" in s -> 1
            s == SOURCE_SUBDL.lowercase(Locale.ROOT) -> 3
            s == SOURCE_SUBTITLECAT.lowercase(Locale.ROOT) -> 4
            else -> 2 // other installed subtitle plugins
        }
    }

    /**
     * True for Latin-American Spanish codes/labels: es-419, es-MX, spl/ea (OpenSubtitles), "latino".
     * OpenSubtitles' "spn" is Spanish from Spain, same table as PC (subtitles.ts / stremio.ts langName).
     */
    fun isLatamSpanish(lang: String, label: String = ""): Boolean {
        val l = lang.trim().lowercase(Locale.ROOT).replace('_', '-')
        val lab = label.lowercase(Locale.ROOT)
        if (l == "spl" || l == "ea" || l == "es-la" || l == "lat") return true
        if ("latin" in lab || "latam" in lab || "latinoam" in lab) return true
        val base = l.substringBefore('-')
        val region = l.substringAfter('-', "")
        return (base == "es" || base == "spa") && region in LATAM_REGIONS
    }

    fun isSpanish(lang: String, label: String = ""): Boolean {
        val l = lang.trim().lowercase(Locale.ROOT)
        val base = l.substringBefore('-').substringBefore('_')
        return isLatamSpanish(lang, label) || base == "es" || base == "spa" || base == "spn" || l == "spanish" ||
            label.lowercase(Locale.ROOT).let { it.startsWith("español") || it.startsWith("spanish") }
    }

    fun isEnglish(lang: String, label: String = ""): Boolean {
        val base = lang.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        return base == "en" || base == "eng" || base == "english" ||
            label.lowercase(Locale.ROOT).let { it.startsWith("inglés") || it.startsWith("english") }
    }

    fun langRank(lang: String, label: String = ""): Int = when {
        isLatamSpanish(lang, label) -> 0
        isSpanish(lang, label) -> 1
        isEnglish(lang, label) -> 2
        else -> 3
    }

    /**
     * The subtitle languages viewers care about that [subs] offers, best first:
     * "latino", "es" (other Spanish), "en". Same as `subtitleAvailability` on PC.
     */
    fun availability(subs: List<ExternalSubtitle>): List<String> {
        val ranks = subs.mapTo(HashSet()) { langRank(it.lang, it.label) }
        return listOf("latino", "es", "en").filterIndexed { rank, _ -> rank in ranks }
    }

    /** A real scene/file name, not a generic `stream.mp4` or a UI label like "Xuper · 720p". */
    fun looksLikeRelease(name: String): Boolean {
        val episodeOrYear = Regex("""\b(?:s\d{1,2}e\d{1,3}|(?:19|20)\d{2})\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(name)
        val quality = Regex("""\b(?:2160p|1080p|720p|480p)\b""", RegexOption.IGNORE_CASE).containsMatchIn(name)
        val source = Regex("""\b(?:web[- ]?dl|webrip|bluray|brrip|hdtv|x264|x265|hevc)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(name)
        return episodeOrYear || (quality && source)
    }

    /**
     * One subtitle's match against the active file: embedded/local first, then language,
     * exact release, shared release tokens, FPS and duration. Keeps only what the viewer
     * needs (Latin Spanish, Spanish, English) and never the first random file.
     */
    fun matchScore(sub: ExternalSubtitle, release: String = "", videoFps: Double = 0.0): Int {
        if (sub.source == SOURCE_LOCAL || sub.id.startsWith("src_")) return 10_000 - langRank(sub.lang, sub.label)
        val rank = langRank(sub.lang, sub.label)
        var score = 300 - rank * 100
        val subRelease = sub.release.ifBlank { sub.label }
        val subKey = releaseKey(subRelease)
        if (release.isNotBlank() && subKey.isNotBlank() && subKey == releaseKey(release)) {
            score += 600
        } else {
            score += minOf(240, sharedTokens(releaseTokens(subRelease), releaseTokens(release)) * 30)
        }
        if (sub.fps > 0.0 && videoFps > 0.0) {
            val diff = kotlin.math.abs(sub.fps - videoFps)
            if (diff <= 0.05) score += 120 else if (diff > 0.5) score -= 60
        }
        return score
    }

    private fun releaseKey(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace(Regex("""\.[a-z0-9]{2,4}$"""), "")
            .replace(Regex("""[^a-z0-9]+"""), "")

    private fun releaseTokens(text: String): Set<String> {
        val stop = setOf("the", "and", "with", "spanish", "latino", "espanol", "español", "ingles", "inglés", "sub", "subs", "srt")
        return text.lowercase(Locale.ROOT)
            .replace(Regex("""\.[a-z0-9]{2,4}$"""), "")
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length > 2 && it !in stop }
            .toSet()
    }

    private fun sharedTokens(a: Set<String>, b: Set<String>): Int = a.count { it in b }

    /**
     * Best match first, then language. Embedded/local tracks always come first. At most
     * [perLanguage] entries per language (Latin Spanish, Spanish, English), so the TV
     * player panel stays small and fast.
     */
    fun order(
        subs: List<ExternalSubtitle>,
        release: String = "",
        perLanguage: Int = PER_LANGUAGE,
        videoFps: Double = 0.0,
    ): List<ExternalSubtitle> {
        val ranked = subs.distinctBy { it.url }
            .sortedWith(
                compareByDescending<ExternalSubtitle> { matchScore(it, release, videoFps) }
                    .thenBy { sourceRank(it.source) },
            )
        val counts = IntArray(3)
        val out = ArrayList<ExternalSubtitle>(minOf(subs.size, perLanguage * 3 + 2))
        for (sub in ranked) {
            if (sub.source == SOURCE_LOCAL || sub.id.startsWith("src_")) {
                out += sub
                continue
            }
            val rank = langRank(sub.lang, sub.label)
            if (rank > 2) continue
            if (counts[rank] >= perLanguage) continue
            counts[rank]++
            out += sub
        }
        return out
    }

    /** Adds a source's results to what the player already lists. */
    fun merge(
        current: List<ExternalSubtitle>,
        added: List<ExternalSubtitle>,
        release: String = "",
        videoFps: Double = 0.0,
    ): List<ExternalSubtitle> =
        if (added.isEmpty()) current else order(current + added, release, PER_LANGUAGE, videoFps)

    /**
     * `tsdbSearch` response -> subtitles. Only http(s) URLs are kept (the core serves them
     * on 127.0.0.1 through `proxySubtitles`).
     */
    fun parseTsdb(res: JsonObject?): List<ExternalSubtitle> {
        if (res == null) return emptyList()
        if ((res["available"] as? JsonPrimitive)?.booleanOrNull == false) return emptyList()
        return MetaJson.arr(res["subtitles"]).mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val url = MetaJson.text(o, "url")
            if (!url.startsWith("http://") && !url.startsWith("https://")) return@mapIndexedNotNull null
            val lang = MetaJson.text(o, "lang").lowercase(Locale.ROOT)
            val label = MetaJson.text(o, "label").ifBlank { lang.uppercase(Locale.ROOT).ifBlank { "Subtítulo" } }
            ExternalSubtitle(
                id = MetaJson.text(o, "id").ifBlank { "tsdb_$idx" },
                url = url,
                lang = lang,
                label = label,
                source = "The Subtitle DB",
                release = MetaJson.text(o, "release"),
                fps = num(o, "fps"),
                durationSec = num(o, "durationSec"),
            )
        }
    }

    private fun num(o: JsonObject, key: String): Double =
        (o[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: 0.0

    /**
     * `subdlSearch` response -> subtitles; empty on `available:false`, an error or bad entries.
     * Only http(s) URLs are kept (the core serves them on 127.0.0.1).
     */
    fun parseSubdl(res: JsonObject?): List<ExternalSubtitle> {
        if (res == null) return emptyList()
        if ((res["available"] as? JsonPrimitive)?.booleanOrNull == false) return emptyList()
        return MetaJson.arr(res["subtitles"]).mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val url = MetaJson.text(o, "url")
            if (!url.startsWith("http://") && !url.startsWith("https://")) return@mapIndexedNotNull null
            val lang = MetaJson.text(o, "lang").lowercase(Locale.ROOT)
            ExternalSubtitle(
                id = "subdl_" + MetaJson.text(o, "id").ifBlank { idx.toString() },
                url = url,
                lang = lang,
                label = MetaJson.text(o, "label").ifBlank { lang.uppercase(Locale.ROOT).ifBlank { "Subtítulo" } },
                source = SOURCE_SUBDL,
            )
        }
    }
}
