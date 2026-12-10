package com.techpoint.opentv.ui.player

import kotlin.math.abs
import kotlin.math.roundToLong

/** Parsed SRT/WebVTT subtitle cue in milliseconds. */
data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

/**
 * Pure subtitle parser and cue lookup for Android/Fire TV.
 * Keeps external subtitles in memory so delay adjustments and 1-tap sync apply instantaneously
 * without reloading ExoPlayer.
 */
object SubtitleSync {
    private const val ONE_TAP_WINDOW_MS = 20_000L
    private const val MAX_DELAY_MS = 60_000L

    private val TIME_LINE_RE = Regex("""([0-9:.,]+)\s*-->\s*([0-9:.,]+)""")
    private val HTML_TAG_RE = Regex("""<[^>]+>""")
    private val ASS_TAG_RE = Regex("""\{\\[^}]*\}""")

    private fun parseTimestampMs(raw: String): Long {
        val parts = raw.trim().replace(',', '.').split(':')
        return when (parts.size) {
            3 -> {
                val h = parts[0].toLongOrNull() ?: return -1L
                val m = parts[1].toLongOrNull() ?: return -1L
                val s = parts[2].toDoubleOrNull() ?: return -1L
                ((h * 3600.0 + m * 60.0 + s) * 1000.0).roundToLong()
            }
            2 -> {
                val m = parts[0].toLongOrNull() ?: return -1L
                val s = parts[1].toDoubleOrNull() ?: return -1L
                ((m * 60.0 + s) * 1000.0).roundToLong()
            }
            else -> -1L
        }
    }

    private fun cleanText(raw: String): String =
        raw.replace(HTML_TAG_RE, "")
            .replace(ASS_TAG_RE, "")
            .replace("\\N", "\n")
            .replace("&nbsp;", " ", ignoreCase = true)
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'", ignoreCase = true)
            .replace("&apos;", "'", ignoreCase = true)
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

    /** Parses SRT or WebVTT text into cues sorted by start time. */
    fun parseCues(raw: String): List<SubtitleCue> {
        val normalized = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val blocks = normalized.split(Regex("""\n[ \t]*\n"""))
        val out = ArrayList<SubtitleCue>(blocks.size)
        for (block in blocks) {
            val lines = block.split('\n')
            val timeIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeIdx < 0) continue
            val m = TIME_LINE_RE.find(lines[timeIdx]) ?: continue
            val start = parseTimestampMs(m.groupValues[1])
            val end = parseTimestampMs(m.groupValues[2])
            if (start < 0L || end <= start) continue
            val text = cleanText(lines.drop(timeIdx + 1).joinToString("\n"))
            if (text.isNotEmpty()) out.add(SubtitleCue(start, end, text))
        }
        out.sortWith(compareBy<SubtitleCue> { it.startMs }.thenBy { it.endMs })
        return out
    }

    /** Active subtitle lines at [timeMs] (overlapping cues stacked in order). */
    fun cueLinesAt(cues: List<SubtitleCue>, timeMs: Long): List<String> {
        if (cues.isEmpty()) return emptyList()
        var lo = 0
        var hi = cues.lastIndex
        var idx = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= timeMs) {
                idx = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (idx < 0) return emptyList()
        val hits = ArrayList<String>(2)
        val stop = (idx - 12).coerceAtLeast(0)
        for (i in idx downTo stop) {
            val c = cues[i]
            if (timeMs in c.startMs..c.endMs) hits.add(0, c.text)
        }
        return hits.distinct()
    }

    /** Formats a delay in ms as "+1.5 s", "-0.5 s" or "0.0 s". */
    fun formatDelay(delayMs: Long): String {
        val sec = delayMs / 1000.0
        val sign = if (delayMs > 0L) "+" else ""
        return "$sign%.1f s".format(java.util.Locale.US, sec)
    }
}
