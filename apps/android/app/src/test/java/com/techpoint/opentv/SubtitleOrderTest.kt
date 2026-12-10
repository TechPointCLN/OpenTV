package com.techpoint.opentv

import com.techpoint.opentv.core.addons.SubtitleOrder
import com.techpoint.opentv.core.model.ExternalSubtitle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleOrderTest {
    private fun sub(id: String, lang: String, source: String, label: String = "") =
        ExternalSubtitle(id = id, url = "https://x/$id.srt", lang = lang, label = label, source = source)

    @Test
    fun `availability lists latino, spanish and english once, best first`() {
        val subs = listOf(
            sub("a", "eng", "OpenSubtitles v3"),
            sub("b", "fre", "OpenSubtitles v3"),
            sub("c", "es-419", SubtitleOrder.SOURCE_SUBDL),
            sub("d", "spa", "OpenSubtitles v3"),
            sub("e", "eng", SubtitleOrder.SOURCE_SUBDL),
        )
        assertEquals(listOf("latino", "es", "en"), SubtitleOrder.availability(subs))
        assertEquals(listOf("en"), SubtitleOrder.availability(listOf(sub("x", "en", "OpenSubtitles v3"))))
        assertEquals(emptyList<String>(), SubtitleOrder.availability(listOf(sub("y", "fre", "OpenSubtitles v3"))))
    }

    @Test
    fun `local file wins, then the best language match, capped per language`() {
        val ordered = SubtitleOrder.order(
            listOf(
                sub("cat", "es", SubtitleOrder.SOURCE_SUBTITLECAT),
                sub("dl", "es", SubtitleOrder.SOURCE_SUBDL),
                sub("os", "spa", "OpenSubtitles v3"),
                sub("local", "es", SubtitleOrder.SOURCE_LOCAL),
                sub("other", "es", "Otro plugin de subtítulos"),
            ),
        )
        assertEquals(listOf("local", "os", "other", "dl"), ordered.map { it.id })
    }

    @Test
    fun `Latin-American Spanish, then Spanish, then English, capped at three each`() {
        val os = "OpenSubtitles v3"
        val ordered = SubtitleOrder.order(
            listOf(
                sub("fr", "fre", os),
                sub("en", "eng", os),
                sub("es", "spa", os),
                sub("la", "spl", os),
                sub("dl-en", "en", SubtitleOrder.SOURCE_SUBDL),
                sub("dl-es", "es", SubtitleOrder.SOURCE_SUBDL),
                sub("dl-mx", "es-419", SubtitleOrder.SOURCE_SUBDL),
                sub("dl-lat", "es", SubtitleOrder.SOURCE_SUBDL, label = "Español (Latino)"),
            ),
        )
        assertEquals(
            listOf("la", "dl-mx", "dl-lat", "es", "dl-es", "en", "dl-en"),
            ordered.map { it.id },
        )
        assertFalse(ordered.any { it.id == "fr" })
    }

    @Test
    fun `bundled source subtitles are never dropped by the per-language cap`() {
        val os = "OpenSubtitles v3"
        val subs = (1..6).map { sub("os$it", "spa", os) } + sub("src_xuper_0", "es", "Xuper", label = "Español (Xuper)")
        val ordered = SubtitleOrder.order(subs)
        assertTrue(ordered.any { it.id == "src_xuper_0" })
        assertEquals(3, ordered.count { it.source == os })
    }

    @Test
    fun `language detection`() {
        assertTrue(SubtitleOrder.isLatamSpanish("es-MX"))
        assertTrue(SubtitleOrder.isLatamSpanish("es_419"))
        assertTrue(SubtitleOrder.isLatamSpanish("spl"))
        assertFalse(SubtitleOrder.isLatamSpanish("spn"))
        assertTrue(SubtitleOrder.isSpanish("spn"))
        assertFalse(SubtitleOrder.isLatamSpanish("es-ES"))
        assertFalse(SubtitleOrder.isLatamSpanish("spa"))
        assertTrue(SubtitleOrder.isSpanish("spa"))
        assertTrue(SubtitleOrder.isEnglish("eng"))
        assertEquals(3, SubtitleOrder.langRank("por"))
    }

    @Test
    fun `merge dedupes by URL and caps each language`() {
        val many = (1..12).map { sub("os$it", "eng", "OpenSubtitles v3") }
        val merged = SubtitleOrder.merge(many, listOf(sub("os1", "eng", "OpenSubtitles v3"), sub("cat", "es", SubtitleOrder.SOURCE_SUBTITLECAT)))
        assertEquals(4, merged.size)
        assertEquals("cat", merged.first().id)
        assertEquals(3, merged.count { it.source == "OpenSubtitles v3" })
        assertEquals(many, SubtitleOrder.merge(many, emptyList()))
    }

    @Test
    fun `TSDB response keeps only Spanish and English with release metadata`() {
        val obj = Json.parseToJsonElement(
            """{"available":true,"subtitles":[
                {"id":"tsdb_1","url":"https://api.thesubtitledb.org/get/1","lang":"ea","label":"Español latino · Movie.1080p","release":"Movie.1080p","fps":23.976,"durationSec":7200.0},
                {"id":"tsdb_2","url":"https://api.thesubtitledb.org/get/2","lang":"es","label":"Español","release":"Movie.720p","fps":25.0,"durationSec":7200.0},
                {"id":"tsdb_3","url":"https://api.thesubtitledb.org/get/3","lang":"en","label":"Inglés","release":"Movie.1080p","fps":23.976,"durationSec":7200.0},
                {"id":"tsdb_4","url":"bad-url","lang":"en","label":"Inglés"},
                null
            ]}""",
        ).jsonObject
        val subs = SubtitleOrder.parseTsdb(obj)
        assertEquals(listOf("tsdb_1", "tsdb_2", "tsdb_3"), subs.map { it.id })
        assertEquals("ea", subs[0].lang)
        assertEquals("Movie.1080p", subs[0].release)
        assertEquals(23.976, subs[0].fps, 0.001)
        assertEquals("The Subtitle DB", subs[0].source)
    }

    @Test
    fun `SubDL response is skipped when unavailable and parsed null-safely`() {
        fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject
        assertTrue(SubtitleOrder.parseSubdl(null).isEmpty())
        assertTrue(SubtitleOrder.parseSubdl(obj("""{"available":false,"subtitles":[{"url":"http://127.0.0.1/a"}]}""")).isEmpty())
        assertTrue(SubtitleOrder.parseSubdl(obj("""{"error":"boom"}""")).isEmpty())
        val subs = SubtitleOrder.parseSubdl(
            obj(
                """{"available":true,"subtitles":[
                {"id":"77","lang":"ES-419","label":"Español (Latinoamérica)","url":"http://127.0.0.1:5000/subdl/77.srt?t=x"},
                {"id":null,"lang":null,"label":null,"url":null},
                {"id":"78","lang":"en","label":null,"url":"http://127.0.0.1:5000/subdl/78.srt"},
                null
                ]}""",
            ),
        )
        assertEquals(listOf("subdl_77", "subdl_78"), subs.map { it.id })
        assertEquals("es-419", subs[0].lang)
        assertEquals("EN", subs[1].label)
        assertTrue(subs.all { it.source == SubtitleOrder.SOURCE_SUBDL })
    }
}
