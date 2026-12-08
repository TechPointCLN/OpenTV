package com.techpoint.opentv.core.ranking

import com.techpoint.opentv.core.model.InstalledPlugin
import com.techpoint.opentv.core.model.MediaItem
import com.techpoint.opentv.core.model.SourcePrefs
import com.techpoint.opentv.core.model.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SourceIntelligenceTest {

    @Before
    fun setUp() {
        SourceIntelligence.reset()
    }

    private fun plugin(id: String) = InstalledPlugin(
        id = id,
        name = id,
        url = "https://example.com/$id",
        kind = "kino-js",
        hasStream = true,
        disabled = false,
    )

    private fun torrent(id: String, addonId: String, score: Double, lang: String = "en", quality: String = "1080p", sizeBytes: Long = 2_000_000_000L): StreamSource =
        SourceRanker.enrich(
            StreamSource(
                id = id,
                addonId = addonId,
                addonName = addonId,
                name = "$addonId $quality",
                title = "Movie.$quality.${if (lang == "latino") "Latino" else "English"}",
                infoHash = "hash_$id",
                seeders = 40,
                sizeBytes = sizeBytes,
            ),
        ).copy(score = score)

    @Test
    fun classifiesTitlesIntoFiveBuckets() {
        assertEquals(
            SourceIntelligence.ContentCategory.ANIME,
            SourceIntelligence.classifyTitle(MediaItem(id = "1", title = "A", type = "anime", isAnime = true), 2026),
        )
        assertEquals(
            SourceIntelligence.ContentCategory.KIDS,
            SourceIntelligence.classifyTitle(MediaItem(id = "2", title = "K", type = "movie", genres = listOf("Kids")), 2026),
        )
        assertEquals(
            SourceIntelligence.ContentCategory.SERIES,
            SourceIntelligence.classifyTitle(MediaItem(id = "3", title = "S", type = "series"), 2026),
        )
        assertEquals(
            SourceIntelligence.ContentCategory.MOVIE_RECENT,
            SourceIntelligence.classifyTitle(MediaItem(id = "4", title = "M", type = "movie", year = "2025"), 2026),
        )
        assertEquals(
            SourceIntelligence.ContentCategory.MOVIE_CLASSIC,
            SourceIntelligence.classifyTitle(MediaItem(id = "5", title = "C", type = "movie", year = "1998"), 2026),
        )
    }

    @Test
    fun deterministicCuratedPriorityIgnoresAdaptiveLearning() {
        val t0 = 1_000_000L
        val cat = SourceIntelligence.ContentCategory.MOVIE_RECENT
        repeat(4) {
            SourceIntelligence.recordQueryOutcome("xuper", cat, 0, 10_000L, failed = true, now = t0 + it)
        }
        assertFalse(SourceIntelligence.isInCooldown("xuper", cat, t0 + 5000L))
        assertEquals(0.0, SourceIntelligence.intelligenceScoreBonus("xuper", cat, t0 + 5000L), 0.0)

        val movieWaves = SourceIntelligence.planPluginWaves(
            listOf(plugin("animestv"), plugin("fuentestv"), plugin("xuper"), plugin("other")),
            cat,
            now = t0 + 5000L,
        )
        assertEquals(listOf("xuper", "fuentestv"), movieWaves.wave1.map { it.id })
        val allMovieIds = (movieWaves.wave1 + movieWaves.wave2 + movieWaves.wave3).map { it.id }
        assertFalse("animestv" in allMovieIds)

        val animeWaves = SourceIntelligence.planPluginWaves(
            listOf(plugin("fuentestv"), plugin("animestv"), plugin("xuper")),
            SourceIntelligence.ContentCategory.ANIME,
            now = t0 + 5000L,
        )
        assertEquals(listOf("xuper", "animestv"), animeWaves.wave1.map { it.id })
    }

    @Test
    fun capRankedSourcesGuaranteesTop3PerTorrentProvider() {
        val list = mutableListOf<StreamSource>()
        for (i in 0 until 50) list += torrent("a_$i", "addonA", 1000.0 - i)
        for (i in 0 until 5) {
            list += torrent("b_$i", "addonB", 500.0 - i)
            list += torrent("c_$i", "addonC", 400.0 - i)
        }
        val capped = SourceRanker.capRankedSources(list, SourcePrefs(), maxTotal = 20)
        assertEquals(20, capped.size)
        assertTrue(capped.count { it.addonId == "addonB" } >= SourceRanker.MIN_TORRENTS_PER_PROVIDER)
        assertTrue(capped.count { it.addonId == "addonC" } >= SourceRanker.MIN_TORRENTS_PER_PROVIDER)
    }

    @Test
    fun pickerFiltersAndSortWorkAsExpected() {
        val direct = SourceRanker.enrich(
            StreamSource(
                id = "d1",
                addonId = "cuevana",
                addonName = "Cuevana",
                title = "1080p Latino",
                url = "https://cdn.example.com/v.m3u8",
                isJsPlugin = true,
            ),
        ).copy(score = 850.0)
        val t4k = torrent("t4k", "torrentio", 900.0, "en", "4K", 14_000_000_000L)
        val tLight = torrent("tlight", "mediafusion", 700.0, "latino", "720p", 1_100_000_000L)
        val all = listOf(t4k, direct, tLight)

        assertEquals(listOf("t4k", "tlight"), SourceRanker.applySourcePickerFilters(all, SourceRanker.SourcePickerFilters(type = "torrent")).map { it.id })
        assertEquals(listOf("d1", "tlight"), SourceRanker.applySourcePickerFilters(all, SourceRanker.SourcePickerFilters(lang = "latino")).map { it.id })
        assertEquals(listOf("tlight"), SourceRanker.applySourcePickerFilters(all, SourceRanker.SourcePickerFilters(quality = "light")).map { it.id })
        assertEquals("d1", SourceRanker.applySourcePickerFilters(all, SourceRanker.SourcePickerFilters(sort = "fastest")).first().id)
        assertEquals("t4k", SourceRanker.applySourcePickerFilters(all, SourceRanker.SourcePickerFilters(sort = "quality")).first().id)
    }
}
