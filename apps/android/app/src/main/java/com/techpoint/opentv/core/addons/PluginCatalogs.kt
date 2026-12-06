package com.techpoint.opentv.core.addons

import com.techpoint.opentv.core.model.CommunityPlugin
import com.techpoint.opentv.core.model.InstalledPlugin
import com.techpoint.opentv.core.model.M3uPlaylist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.HttpURLConnection
import java.net.URL

/**
 * Built-in plugins, community recommendations, preset M3U lists and kino JS domain maps
 * kept in 1:1 parity with OpenTV Desktop (`vod-api.js`, `plugins.js`, `channels.js`, `js-plugins.js`).
 */
object PluginCatalogs {

    const val CINEMETA_URL = "https://v3-cinemeta.strem.io/manifest.json"
    const val KITSU_URL = "https://anime-kitsu.strem.fun/manifest.json"
    const val OPENSUBTITLES_URL = "https://opensubtitles-v3.strem.io/manifest.json"

    val BuiltinPlugins: List<InstalledPlugin> = listOf(
        InstalledPlugin(
            id = "default_cinemeta",
            name = "Cinemeta",
            url = CINEMETA_URL,
            baseUrl = "https://v3-cinemeta.strem.io",
            kind = "stremio",
            description = "Catálogo oficial de películas y series",
            builtin = true,
            hasCatalog = true,
            hasMeta = true,
            types = listOf("movie", "series"),
        ),
        InstalledPlugin(
            id = "default_kitsu",
            name = "Anime Kitsu",
            url = KITSU_URL,
            baseUrl = "https://anime-kitsu.strem.fun",
            kind = "stremio",
            description = "Catálogo de anime en emisión, populares y mejor valorados",
            builtin = true,
            hasCatalog = true,
            hasMeta = true,
            types = listOf("anime"),
        ),
        InstalledPlugin(
            id = "default_opensubtitles",
            name = "OpenSubtitles v3",
            url = OPENSUBTITLES_URL,
            baseUrl = "https://opensubtitles-v3.strem.io",
            kind = "stremio",
            description = "Subtítulos automáticos en español y otros idiomas",
            logo = "https://www.strem.io/images/addons/opensubtitles-logo.png",
            builtin = true,
            hasSubtitles = true,
            types = listOf("movie", "series"),
        ),
    )

    fun stremioBaseFromUrl(url: String): String {
        val clean = url.trim()
            .replace(Regex("^stremio://", RegexOption.IGNORE_CASE), "https://")
            .substringBefore("?")
            .removeSuffix("/manifest.json")
            .removeSuffix("/")
        return clean.lowercase()
    }

    /**
     * Installed plugin that only serves live channels (Stremio `tv` / `channel` types).
     * It is listed under "TV en vivo" together with the M3U lists; everything else is "Películas y series".
     */
    fun isLiveTvPlugin(p: InstalledPlugin): Boolean {
        if (p.hasLive || p.kind == "live-web") return true
        val types = p.types.map { it.lowercase() }
        return types.any { it == "tv" || it == "channel" } && types.none { it == "movie" || it == "series" || it == "anime" }
    }

    fun isBuiltinUrl(url: String): Boolean {
        val base = stremioBaseFromUrl(url)
        return BuiltinPlugins.any { stremioBaseFromUrl(it.url) == base }
    }

    /** Returns the known official logo URL for a built-in or community plugin, if any. */
    fun knownLogoFor(url: String): String {
        if (url.isBlank()) return ""
        val base = stremioBaseFromUrl(url)
        BuiltinPlugins.firstOrNull { it.logo.isNotBlank() && stremioBaseFromUrl(it.url) == base }
            ?.let { return it.logo }
        CommunityCatalog.firstOrNull { it.logo.isNotBlank() && stremioBaseFromUrl(it.url) == base }
            ?.let { return it.logo }
        return ""
    }

    /** Ensures Cinemeta, Anime Kitsu and OpenSubtitles are always installed and enabled. */
    fun seedBuiltins(current: List<InstalledPlugin>): List<InstalledPlugin> {
        val builtinByBase = BuiltinPlugins.associateBy { stremioBaseFromUrl(it.url) }
        val list = current.toMutableList()
        for (i in list.indices) {
            val b = builtinByBase[stremioBaseFromUrl(list[i].url)]
            if (b != null) {
                list[i] = list[i].copy(
                    builtin = true,
                    disabled = false,
                    logo = list[i].logo.ifBlank { b.logo },
                )
            }
        }
        val existingBases = list.map { stremioBaseFromUrl(it.url) }.toMutableSet()
        for (builtin in BuiltinPlugins) {
            val base = stremioBaseFromUrl(builtin.url)
            if (base !in existingBases) {
                if (builtin.id == "default_kitsu") {
                    val cinIdx = list.indexOfFirst { stremioBaseFromUrl(it.url) == stremioBaseFromUrl(CINEMETA_URL) }
                    val insertAt = if (cinIdx >= 0) cinIdx + 1 else list.size
                    list.add(insertAt, builtin)
                } else {
                    list.add(builtin)
                }
                existingBases.add(base)
            }
        }
        return list
    }

    val JsPluginHostMap: Map<String, String> = mapOf(
        "addonlatam.duckdns.org" to "xuper-plugin/kino-plugin-addon-latam",
        "bingebang.st" to "syberia1/bingebang",
        "bingebang.to" to "syberia1/bingebang",
        "framextv.cc" to "baskettv23/Framextv",
        "framextv.xyz" to "syberia1/frametv",
        "gnulahd.nu" to "JuanDEVYT/GnulaHD_plugin",
        "latinomegahd.net" to "baskettv23/Latinomegahd",
        "pelispanda.org" to "baskettv23/Pelispanda",
        "pelispro.net" to "baskettv23/Pelispro",
        "sololatino.net" to "xuper-plugin/kino-plugin-sololatino",
        "cuevana3.eu" to "xuper-plugin/kino-plugin-cuevanapro",
        "cinehdplus.org" to "xuper-plugin/kino-plugin-cinehdplus",
        "pelispedia.is" to "xuper-plugin/kino-plugin-pelispedia",
        "serieskao.top" to "xuper-plugin/kino-plugin-serieskao",
        "fuegocine.com" to "JuanDEVYT/FuegoCine_plugin",
        "animeav1.com" to "LifReizei/K-Av1",
        "jkanime.net" to "Susejing/kino-plugin-Jkanime",
        "monoschinos.st" to "syberia1/MonosChinos",
        "pigamer37.alwaysdata.net" to "xuper-plugin/kino-plugin-animes-es",
        "latanime.org" to "sonny-debug12/latanime-kino",
        "doramasyt.com" to "xuper-plugin/kino-plugin-doramasyt",
        "mundodonghua.com" to "xuper-plugin/kino-plugin-mundodonghua",
        "lacartoons.com" to "xuper-plugin/kino-plugin-lacartoons",
        "area-documental.com" to "xuper-plugin/kino-plugin-areadocumental",
        "tvenvivo.org" to "xuper-plugin/kino-plugin-tvenvivo",
    )

    private val RetiredM3uUrls = setOf(
        "https://dearbulut.github.io/iptv/playlists/category/sports.m3u",
        "https://m3u.cl/lista/MX.m3u",
        "https://iptv-org.github.io/iptv/countries/ar.m3u",
        "https://iptv-org.github.io/iptv/countries/co.m3u",
        "https://iptv-org.github.io/iptv/countries/mx.m3u",
        "https://iptv-org.github.io/iptv/languages/spa.m3u",
        "https://iptv-org.github.io/iptv/categories/kids.m3u",
        "https://iptv-org.github.io/iptv/categories/news.m3u",
        "https://iptv-org.github.io/iptv/categories/documentary.m3u",
        "https://iptv-org.github.io/iptv/categories/sports.m3u",
        "https://iptv-org.github.io/iptv/categories/movies.m3u",
        "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plex_mx.m3u",
        "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_ar.m3u",
        "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/samsungtvplus_es.m3u",
        "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_es.m3u",
    )

    fun isRetiredM3uUrl(url: String): Boolean = url.trim().lowercase() in RetiredM3uUrls

    val PresetM3uLists: List<M3uPlaylist> = listOf(
        M3uPlaylist("free_sports_world", "Deportes del Mundo", "https://raw.githubusercontent.com/freecasthub/public-iptv/main/sports.m3u", "Fuentes deportivas oficiales: FIFA+, Red Bull TV, Motorsport.tv, Teledeporte, Esport3 y L’Équipe"),
        M3uPlaylist("official_news_world", "Noticias Oficiales del Mundo", "https://raw.githubusercontent.com/freecasthub/public-iptv/main/news.m3u", "HLS oficial: DW Español, France 24, BBC, ABC News Live, Al Jazeera, NHK World y Euronews"),
        M3uPlaylist("official_channels_world", "Emisoras Oficiales del Mundo", "https://raw.githubusercontent.com/freecasthub/public-iptv/main/playlist.m3u", "Canales públicos y legales verificados: noticias, deportes, cultura, educación y meteorología"),
        M3uPlaylist("free_tv_curated", "TV Gratis Curada", "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8", "Selección HD de canales públicos y FAST: Pluto TV, Plex, Roku, Samsung TV Plus y YouTube"),
        M3uPlaylist("pluto_mx", "Pluto TV México y Latam", "https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_mx.m3u", "200+ canales gratis en español: cine, series, anime, deportes e infantil"),
        M3uPlaylist("es_tdt", "TDTChannels España (Oficial)", "https://www.tdtchannels.com/lists/tv.m3u8", "Canales abiertos verificados con guía de programación"),
    )

    val CommunityCatalog: List<CommunityPlugin> = listOf(
        CommunityPlugin(
            id = "cuevana_pro",
            name = "Cuevana Pro",
            url = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-cuevanapro/HEAD/kino-plugin.json",
            description = "Catálogo amplio de películas y series en español latino y subtitulado",
            category = "directas",
            kind = "kino-js",
            logo = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-cuevanapro/HEAD/icon.png",
            tvEssential = true,
            recommendedRankTv = 1,
            recommendedRankPhone = 1,
        ),
        CommunityPlugin(
            id = "pelispedia",
            name = "Pelispedia",
            url = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-pelispedia/HEAD/kino-plugin.json",
            description = "Películas y series en español latino, castellano y subtitulado sin torrents",
            category = "directas",
            kind = "kino-js",
            logo = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-pelispedia/HEAD/icon.png",
            tvEssential = true,
            recommendedRankTv = 2,
        ),
        CommunityPlugin(
            id = "framextv_plus",
            name = "FrameXTV +",
            url = "https://raw.githubusercontent.com/syberia1/frametv/HEAD/kino-plugin.json",
            description = "Catálogo completo de FrameXTV en español latino, subtitulado y castellano",
            category = "directas",
            kind = "kino-js",
            logo = "https://raw.githubusercontent.com/syberia1/frametv/HEAD/icon.png",
            tvEssential = true,
            recommendedRankPhone = 2,
        ),
        CommunityPlugin(
            id = "cinehd_plus",
            name = "CineHD Plus",
            url = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-cinehdplus/HEAD/kino-plugin.json",
            description = "Estrenos y series en HD en español latino y castellano",
            category = "directas",
            kind = "kino-js",
            logo = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-cinehdplus/HEAD/icon.png",
        ),
        CommunityPlugin(
            id = "sololatino",
            name = "SoloLatino",
            url = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-sololatino/HEAD/kino-plugin.json",
            description = "Películas, series, anime y doramas en latino desde SoloLatino",
            category = "directas",
            kind = "kino-js",
            logo = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-sololatino/HEAD/icon.png",
            tvEssential = true,
            recommendedRankTv = 4,
        ),
        CommunityPlugin(
            id = "serieskao",
            name = "SeriesKao",
            url = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-serieskao/HEAD/kino-plugin.json",
            description = "Series, anime, doramas y películas en español desde SeriesKao",
            category = "directas",
            kind = "kino-js",
            logo = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-serieskao/HEAD/icon.png",
            tvEssential = true,
            recommendedRankTv = 5,
        ),
        CommunityPlugin(
            id = "pelispanda",
            name = "Pelispanda",
            url = "https://raw.githubusercontent.com/baskettv23/Pelispanda/HEAD/kino-plugin.json",
            description = "Películas, series y anime HD de Pelispanda en latino y castellano",
            category = "directas",
            kind = "kino-js",
            logo = "https://raw.githubusercontent.com/baskettv23/Pelispanda/HEAD/icon.png",
        ),
        CommunityPlugin(
            id = "animes_es",
            name = "AnimES",
            url = "https://pigamer37.alwaysdata.net/manifest.json",
            description = "Anime en español latino y subtitulado con enlaces directos desde AnimES",
            category = "directas",
            kind = "stremio",
            logo = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-animes-es/HEAD/icon.png",
            tvEssential = true,
        ),
        CommunityPlugin(
            id = "area_documental",
            name = "Área Documental",
            url = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-areadocumental/HEAD/kino-plugin.json",
            description = "Más de 2.000 documentales en español con capítulos y subtítulos",
            category = "documentales",
            kind = "kino-js",
            logo = "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-areadocumental/HEAD/icon.png",
        ),
        CommunityPlugin(
            id = "torrentio",
            name = "Torrentio",
            url = "https://torrentio.strem.fun/manifest.json",
            description = "El catálogo torrent más amplio con audio latino, castellano, 4K HDR y Dolby",
            category = "torrents",
            kind = "stremio",
            logo = "https://torrentio.strem.fun/images/logo_v1.png",
            tvEssential = true,
            recommendedRankTv = 3,
            recommendedRankPhone = 3,
        ),
        CommunityPlugin(
            id = "deepflix",
            name = "DeepFlix",
            url = "https://mg.homelabx.qzz.io/manifest.json",
            description = "Fuente latina; actualmente no devuelve enlaces verificados",
            category = "directas",
            kind = "stremio",
        ),
        CommunityPlugin(
            id = "notorrent",
            name = "NoTorrent",
            url = "https://addon.notorrent2.workers.dev/manifest.json",
            description = "Películas y series en español desde los catálogos de Netflix, Disney+, Max, Prime Video, Apple TV+ y más",
            category = "directas",
            kind = "stremio",
        ),
        CommunityPlugin(
            id = "torrentsdb",
            name = "TorrentsDB",
            url = "https://torrentsdb.com/manifest.json",
            description = "Fuentes torrent sin debrid, con proveedores y estrenos en varios idiomas",
            category = "torrents",
            kind = "stremio",
            tvEssential = true,
        ),
        CommunityPlugin(
            id = "peerflix_es",
            name = "Peerflix ES",
            url = "https://addon.peerflix.mov/language=es,en/manifest.json",
            description = "Películas y series con audio en español latino y castellano primero",
            category = "torrents",
            kind = "stremio",
            logo = "https://peerflix.mov/static/logo.png",
            tvEssential = true,
        ),
        CommunityPlugin(
            id = "torrentclaw",
            name = "TorrentClaw",
            url = "https://torrentclaw.com/api/stremio/manifest.json",
            description = "Más de 30 fuentes de películas y series con audio en español e inglés",
            category = "torrents",
            kind = "stremio",
            logo = "https://torrentclaw.com/icon-512.png",
        ),
        CommunityPlugin(
            id = "streaming_catalogs",
            name = "Streaming Catalogs",
            url = "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/manifest.json",
            description = "Tendencias de Netflix, Max, Disney+, Prime Video y Apple TV+",
            category = "catalogos",
            kind = "stremio",
            logo = "https://play-lh.googleusercontent.com/TBRwjS_qfJCSj1m7zZB93FnpJM5fSpMA_wUlFDLxWAb45T9RmwBvQd5cWR5viJJOhkI",
        ),
        CommunityPlugin(
            id = "imdb_catalogs",
            name = "IMDb Catalogs",
            url = "https://1fe84bc728af-imdb-catalogs.baby-beamup.club/manifest.json",
            description = "Listas populares y mejor valoradas de películas y series de IMDb",
            category = "catalogos",
            kind = "stremio",
            logo = "https://londonfeministfilmfestival.files.wordpress.com/2017/05/imdb-logo.png",
        ),
        CommunityPlugin(
            id = "subtitles_website",
            name = "Subtitles Website",
            url = "https://subtitles.website/stremio/manifest.json",
            description = "Más de 630.000 subtítulos en español y otros idiomas",
            category = "subtitulos",
            kind = "stremio",
            tvEssential = true,
        ),
    ) + PresetM3uLists.map { list ->
        val tvEss = list.id in setOf(
            "free_sports_world",
            "official_news_world",
            "official_channels_world",
            "free_tv_curated",
            "pluto_mx",
            "es_tdt",
        )
        val cat = when (list.id) {
            "pluto_mx", "free_tv_curated", "official_channels_world" -> "gratis"
            "free_sports_world" -> "deportes"
            "official_news_world" -> "noticias"
            else -> "paises"
        }
        CommunityPlugin(
            id = "m3u_${list.id}",
            name = list.name,
            url = list.url,
            description = list.description,
            category = cat,
            kind = "m3u",
            tvEssential = tvEss,
        )
    }

    val PluginCategories: List<Pair<String, String>> = listOf(
        "all" to "Todas",
        "recomendados" to "Recomendados",
        "directas" to "Fuentes directas",
        "torrents" to "Torrents",
        "catalogos" to "Catálogos",
        "subtitulos" to "Subtítulos",
        "gratis" to "Televisión gratis",
        "deportes" to "Deportes en vivo",
        "paises" to "TV por país",
        "noticias" to "Noticias",
        "infantil" to "Infantil",
        "cine" to "Cine TV",
        "documentales" to "Documentales",
    )

    const val COMMUNITY_CATALOG_URL =
        "https://raw.githubusercontent.com/TechPointCLN/OpenTV/main/community-sources.json"

    private const val COMMUNITY_CACHE_TTL_MS = 15L * 60_000L
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile private var cachedCommunity: Pair<Long, List<CommunityPlugin>>? = null

    private fun isHttps(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) && !url.any { it.isWhitespace() }

    /** Validates a remote `community-sources.json` payload into safe [CommunityPlugin] entries. */
    fun parseCommunityCatalog(rawJson: String): List<CommunityPlugin> {
        val root = runCatching { jsonParser.parseToJsonElement(rawJson) }.getOrNull() ?: return emptyList()
        val arr = when (root) {
            is JsonArray -> root
            is JsonObject -> root["sources"] as? JsonArray
            else -> null
        } ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<CommunityPlugin>(arr.size)
        for (el in arr) {
            val o = el as? JsonObject ?: continue
            val id = (o["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val url = (o["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val kind = (o["kind"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (id.isEmpty() || name.isEmpty() || !isHttps(url)) continue
            if (kind != "stremio" && kind != "kino-js" && kind != "m3u") continue
            if (!seen.add(id)) continue
            val desc = (o["description"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val cat = (o["category"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().ifEmpty { "directas" }
            val logoRaw = (o["logo"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val logo = if (isHttps(logoRaw)) logoRaw else ""
            val rec = (o["recommendedRank"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: 0
            val tvEss = (o["tvEssential"] as? JsonPrimitive)?.booleanOrNull ?: true
            val pcOnly = (o["pcOnly"] as? JsonPrimitive)?.booleanOrNull ?: false
            out += CommunityPlugin(
                id = id,
                name = name,
                url = url,
                description = desc,
                category = cat,
                kind = kind,
                logo = logo,
                recommendedRankTv = rec,
                recommendedRankPhone = rec,
                tvEssential = tvEss,
                pcOnly = pcOnly,
            )
        }
        return out
    }

    /** Instant list for first paint: last fetched remote catalog, else bundled fallback. */
    fun cachedCommunityOrDefault(): List<CommunityPlugin> = cachedCommunity?.second ?: CommunityCatalog

    /** Fetches the live community catalog from GitHub (15 min TTL), falling back to bundled list. */
    suspend fun loadCommunityCatalog(force: Boolean = false): List<CommunityPlugin> {
        val hit = cachedCommunity
        if (!force && hit != null && System.currentTimeMillis() - hit.first < COMMUNITY_CACHE_TTL_MS) {
            return hit.second
        }
        val fetched = withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(COMMUNITY_CATALOG_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6_000
                    readTimeout = 6_000
                    useCaches = false
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "OpenTV")
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching emptyList()
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    parseCommunityCatalog(text)
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(emptyList())
        }
        if (fetched.isNotEmpty()) {
            cachedCommunity = System.currentTimeMillis() to fetched
            return fetched
        }
        return hit?.second ?: CommunityCatalog
    }
}
