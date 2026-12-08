package com.techpoint.opentv.ui.plugins

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerOff
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techpoint.opentv.core.addons.PluginCatalogs
import com.techpoint.opentv.core.addons.PluginInspectResult
import com.techpoint.opentv.core.addons.StremioClient
import com.techpoint.opentv.service.RustServiceBridge
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import com.techpoint.opentv.core.model.CommunityPlugin
import com.techpoint.opentv.core.model.InstalledPlugin
import com.techpoint.opentv.core.model.M3uPlaylist
import com.techpoint.opentv.core.model.SourcePrefs
import com.techpoint.opentv.ui.components.OpenTvRoundIconButton
import com.techpoint.opentv.ui.components.rememberFocus
import com.techpoint.opentv.ui.settings.RequestFocusOnStart
import com.techpoint.opentv.ui.settings.SetButton
import com.techpoint.opentv.ui.settings.SetColors
import com.techpoint.opentv.ui.settings.SetPanelTitle
import com.techpoint.opentv.ui.settings.SetSubTabs
import com.techpoint.opentv.ui.settings.SetTextField
import com.techpoint.opentv.ui.settings.outerRing
import com.techpoint.opentv.ui.settings.setBoost
import com.techpoint.opentv.ui.settings.tsp
import com.techpoint.opentv.ui.theme.LocalOpenTvUi
import com.techpoint.opentv.ui.theme.OpenTvColors
import kotlinx.coroutines.launch
import java.text.Normalizer

/**
 * Legacy route kept for phones / backwards compatibility: it only wraps [PluginsPanel].
 * On TV the panel lives inside Ajustes ("Plugins" entry, section id "sources").
 */
@Composable
fun PluginsScreen(
    stremio: StremioClient,
    installedPlugins: List<InstalledPlugin>,
    m3uPlaylists: List<M3uPlaylist>,
    sourcePrefs: SourcePrefs,
    pendingInstallUrl: String? = null,
    onConsumePendingInstall: () -> Unit = {},
    onInstallPlugin: (InstalledPlugin) -> Unit,
    onRemovePlugin: (String) -> Unit,
    onSetAllowLan: (String, Boolean) -> Unit,
    onAddM3u: (M3uPlaylist) -> Unit,
    onSetM3uEnabled: ((String, Boolean) -> Unit)? = null,
    onRemoveM3u: (String) -> Unit,
    onUpdateSourcePrefs: ((SourcePrefs) -> SourcePrefs) -> Unit,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit,
    onSetPluginDisabled: ((String, Boolean) -> Unit)? = null,
    onMovePlugin: ((String, Int) -> Unit)? = null,
    onRefreshSources: (() -> Unit)? = null,
) {
    val ui = LocalOpenTvUi.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OpenTvColors.BgCanvas)
            .then(if (ui.isTv) Modifier else Modifier.statusBarsPadding()),
    ) {
        if (!ui.isTv) {
            Row(Modifier.padding(start = 16.dp, top = 10.dp)) {
                OpenTvRoundIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", onBack, size = 40.dp)
            }
        }
        PluginsPanel(
            stremio = stremio,
            installedPlugins = installedPlugins,
            m3uPlaylists = m3uPlaylists,
            sourcePrefs = sourcePrefs,
            onInstallPlugin = onInstallPlugin,
            onRemovePlugin = onRemovePlugin,
            onSetAllowLan = onSetAllowLan,
            onAddM3u = onAddM3u,
            onSetM3uEnabled = onSetM3uEnabled,
            onRemoveM3u = onRemoveM3u,
            onUpdateSourcePrefs = onUpdateSourcePrefs,
            onShowToast = onShowToast,
            contentPadding = if (ui.isTv) {
                PaddingValues(start = 40.dp, top = 52.dp, end = 55.dp, bottom = 40.dp)
            } else {
                PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 28.dp)
            },
            pendingInstallUrl = pendingInstallUrl,
            onConsumePendingInstall = onConsumePendingInstall,
            onSetPluginDisabled = onSetPluginDisabled,
            onMovePlugin = onMovePlugin,
            onRefreshSources = onRefreshSources,
        )
    }
}

private class CommunitySub(val id: String, val title: String, val items: List<CommunityPlugin>)

private class CommunityGroup(val id: String, val title: String, val sub: String, val subs: List<CommunitySub>)

private class CommunitySectionDef(
    val id: String,
    val title: String,
    val sub: String,
    val match: (CommunityPlugin) -> Boolean,
    val subs: List<Triple<String, String, (CommunityPlugin) -> Boolean>>,
)

private val VodCategories = setOf("directas", "torrents", "catalogos", "subtitulos")

private val TvListCategories = setOf("paises", "noticias", "infantil", "cine", "documentales", "musica")

/** "Películas y series" (VOD plugins) then "TV en vivo" (M3U lists), mirroring "Mis plugins". */
private val CommunitySectionsDef = listOf(
    CommunitySectionDef(
        id = "vod",
        title = "Películas y series",
        sub = "Fuentes, catálogos y subtítulos para películas, series y anime",
        match = { it.kind != "m3u" && it.category in VodCategories },
        subs = listOf(
            Triple("directas", "Fuentes directas", { p: CommunityPlugin -> p.category == "directas" }),
            Triple("torrents", "Torrents", { p: CommunityPlugin -> p.category == "torrents" }),
            Triple("catalogos", "Catálogos y sagas", { p: CommunityPlugin -> p.category == "catalogos" }),
            Triple("subtitulos", "Subtítulos", { p: CommunityPlugin -> p.category == "subtitulos" }),
        ),
    ),
    CommunitySectionDef(
        id = "live",
        title = "TV en vivo",
        sub = "Listas de canales gratis, deportes y TV por país",
        match = { it.kind == "m3u" || it.category !in VodCategories },
        subs = listOf(
            Triple("gratis", "Televisión gratis", { p: CommunityPlugin -> p.category == "gratis" }),
            Triple("deportes", "Deportes en vivo", { p: CommunityPlugin -> p.category == "deportes" }),
            Triple("paises", "TV por país y temática", { p: CommunityPlugin -> p.category in TvListCategories }),
            // Safety net: any other live category still gets a home.
            Triple("otros", "Otras listas", { p: CommunityPlugin -> p.category !in TvListCategories && p.category != "gratis" && p.category != "deportes" }),
        ),
    ),
)

private fun norm(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

/**
 * v1 Plugins panel (`screens/plugins.js`, `11-fuentes-stremio.css`) as one lazy grid:
 * title, pill tabs "Instalados" / "Comunidad", "Agregar plugin" and card grids.
 * Instalados = "Mis plugins", split into "Películas y series" / "TV en vivo".
 * OK on an installed card opens "Configurar"; OK on a community card adds it.
 * The bundled plugins (Cinemeta, Anime Kitsu, OpenSubtitles v3) are internal fallbacks: never listed.
 * Nothing here opens a browser, a WebView or another Activity.
 */
@Composable
fun PluginsPanel(
    stremio: StremioClient,
    installedPlugins: List<InstalledPlugin>,
    m3uPlaylists: List<M3uPlaylist>,
    sourcePrefs: SourcePrefs,
    onInstallPlugin: (InstalledPlugin) -> Unit,
    onRemovePlugin: (String) -> Unit,
    onSetAllowLan: (String, Boolean) -> Unit,
    onAddM3u: (M3uPlaylist) -> Unit,
    onSetM3uEnabled: ((String, Boolean) -> Unit)? = null,
    onRemoveM3u: (String) -> Unit,
    onUpdateSourcePrefs: ((SourcePrefs) -> SourcePrefs) -> Unit,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    pendingInstallUrl: String? = null,
    onConsumePendingInstall: () -> Unit = {},
    onSetPluginDisabled: ((String, Boolean) -> Unit)? = null,
    onMovePlugin: ((String, Int) -> Unit)? = null,
    onRefreshSources: (() -> Unit)? = null,
) {
    val ui = LocalOpenTvUi.current
    val scope = rememberCoroutineScope()

    var tab by remember { mutableStateOf("mine") } // "mine" | "community"
    var catFilter by remember { mutableStateOf("all") }
    var catModalOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var installDialogOpen by remember { mutableStateOf(false) }
    var pendingConfirmUrl by remember { mutableStateOf<String?>(null) }
    var configPluginUrl by remember { mutableStateOf<String?>(null) }
    var configM3uUrl by remember { mutableStateOf<String?>(null) }
    var busyUrls by remember { mutableStateOf(emptySet<String>()) }
    var selectedCardKey by remember { mutableStateOf<String?>(null) }
    var returnFocusCardKey by remember { mutableStateOf<String?>(null) }
    var pendingRemoveTarget by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    LaunchedEffect(tab) {
        if (tab != "mine") selectedCardKey = null
    }

    BackHandler(
        enabled = tab == "mine" &&
            selectedCardKey != null &&
            configPluginUrl == null &&
            configM3uUrl == null &&
            pendingRemoveTarget == null &&
            !installDialogOpen &&
            pendingConfirmUrl == null,
    ) {
        returnFocusCardKey = selectedCardKey
        selectedCardKey = null
    }

    fun isPrivateHost(url: String): Boolean = runCatching {
        val host = java.net.URI(url).host?.lowercase().orEmpty()
        host == "localhost" || host.startsWith("127.") || host.startsWith("10.") ||
            host.startsWith("192.168.") || Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\.").containsMatchIn(host) ||
            host.startsWith("169.254.") || host == "::1" || host.endsWith(".local")
    }.getOrDefault(false)
    fun looksLikeM3u(url: String): Boolean =
        Regex("\\.m3u8?(\\?|#|$)", RegexOption.IGNORE_CASE).containsMatchIn(url) ||
            (url.contains("get.php?", true) && url.contains("username=", true))
    fun isShortCode(v: String): Boolean =
        Regex("^\\d{4,9}$").matches(v) || Regex("^![A-Za-z0-9_-]{2,48}$").matches(v) || Regex("^[A-Za-z0-9_-]{4,48}$").matches(v)
    fun looksLikeDirectMedia(v: String): Boolean =
        v.startsWith("magnet:?", true) || Regex("\\.(mp4|mkv|webm|avi|mov|m4v|ts|m3u8)(\\?|#|$)", RegexOption.IGNORE_CASE).containsMatchIn(v)

    fun installFromUrl(raw: String, customName: String = "") {
        val input = raw.trim()
        if (input.isBlank() || input in busyUrls) return
        busyUrls = busyUrls + input
        onShowToast("Agregando ${customName.ifBlank { "fuente" }}…")
        scope.launch {
            try {
                var clean = input
                if (isShortCode(input) && !input.startsWith("http://") && !input.startsWith("https://")) {
                    val r = RustServiceBridge.callRpc("resolveShortCode", buildJsonObject { put("code", input) })
                    clean = (r["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (clean.isBlank()) throw IllegalStateException((r["errorText"] as? JsonPrimitive)?.contentOrNull ?: "No se pudo resolver el código corto")
                }

                if (looksLikeM3u(clean)) {
                    val allowLan = isPrivateHost(clean)
                    val res = RustServiceBridge.callRpc("fetchM3u", buildJsonObject { put("url", clean); put("allowLan", allowLan) })
                    val channels = (res["channels"] as? JsonArray)
                    if (channels == null || channels.isEmpty()) {
                        throw IllegalStateException((res["errorText"] as? JsonPrimitive)?.contentOrNull ?: "La lista M3U no contiene canales válidos")
                    }
                    val name = customName.ifBlank {
                        if (clean.contains("get.php?", true)) "Cuenta Xtream" else clean.substringAfterLast('/').substringBefore('?').ifBlank { "Lista TV" }
                    }
                    onAddM3u(M3uPlaylist(id = "m3u_${clean.hashCode()}", name = name, url = clean, description = "${channels.size} canales en vivo", allowLan = allowLan))
                    onShowToast("Lista agregada · ${channels.size} canales")
                    return@launch
                }

                if (looksLikeDirectMedia(clean)) {
                    val isMagnet = clean.startsWith("magnet:?", true)
                    val name = customName.ifBlank { if (isMagnet) "Magnet directo" else "Video directo" }
                    onInstallPlugin(
                        InstalledPlugin(
                            id = "direct_${clean.hashCode()}",
                            name = name,
                            url = clean,
                            kind = "stremio",
                            description = if (isMagnet) "Fuente magnet directa" else "Fuente de video directa",
                            hasStream = true,
                            types = listOf("movie", "series"),
                        ),
                    )
                    onShowToast("$name agregado")
                    return@launch
                }

                val inspect = stremio.inspectPlugin(clean)
                var handled = false
                inspect.onSuccess { r ->
                    when (r) {
                        is PluginInspectResult.Plugin -> {
                            val pluginToSave = if (customName.isNotBlank()) r.plugin.copy(name = customName.trim()) else r.plugin
                            onInstallPlugin(pluginToSave)
                            onShowToast("Se agregó ${pluginToSave.name}")
                            handled = true
                        }
                        is PluginInspectResult.Collection -> {
                            var added = 0
                            for (ad in r.addons) {
                                val sub = stremio.inspectPlugin(ad.url)
                                sub.onSuccess { sr -> if (sr is PluginInspectResult.Plugin) { onInstallPlugin(sr.plugin); added++ } }
                            }
                            if (added == 0) throw IllegalStateException("No se pudo instalar ninguna fuente de la colección")
                            onShowToast("Colección “${r.name}”: $added fuentes agregadas")
                            handled = true
                        }
                    }
                }.onFailure { err ->
                    val isExplicitManifest = Regex("/(?:manifest|kino-plugin)\\.json(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(clean)
                    val canTryM3u = !isExplicitManifest && (
                        clean.startsWith("http://") ||
                            clean.startsWith("https://") ||
                            Regex("^[a-z0-9.-]+\\.[a-z]{2,}([/:].*)?$", RegexOption.IGNORE_CASE).matches(clean)
                        )
                    if (canTryM3u) {
                        val m3uUrl = if (clean.startsWith("http://") || clean.startsWith("https://")) clean else "https://$clean"
                        val m3uRes = runCatching {
                            RustServiceBridge.callRpc("fetchM3u", buildJsonObject { put("url", m3uUrl); put("allowLan", isPrivateHost(m3uUrl)) })
                        }.getOrNull()
                        val ch = (m3uRes?.get("channels") as? JsonArray)
                        if (ch != null && ch.isNotEmpty()) {
                            val allowLan = isPrivateHost(m3uUrl)
                            val name = customName.ifBlank { m3uUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Lista TV" } }
                            onAddM3u(M3uPlaylist(id = "m3u_${m3uUrl.hashCode()}", name = name, url = m3uUrl, description = "${ch.size} canales en vivo", allowLan = allowLan))
                            onShowToast("Lista agregada · ${ch.size} canales")
                            handled = true
                        }
                    }
                    if (!handled) throw (err as? Exception ?: IllegalStateException(err.message ?: "No se pudo agregar la fuente"))
                }
                if (!handled) { /* already thrown */ }
            } catch (err: Exception) {
                onShowToast(err.message ?: "No se pudo agregar la fuente")
            } finally {
                busyUrls = busyUrls - input
            }
        }
    }

    LaunchedEffect(pendingInstallUrl) {
        if (!pendingInstallUrl.isNullOrBlank()) {
            // A `stremio://` link from another app must never install silently.
            // Normalize to HTTPS and ask the user first; plain HTTP is refused.
            val normalized = stremio.normalizeManifestUrl(pendingInstallUrl.trim())
            if (normalized.startsWith("https://", ignoreCase = true)) {
                pendingConfirmUrl = normalized
            } else {
                onShowToast("Solo se permiten enlaces HTTPS para instalar fuentes")
            }
            onConsumePendingInstall()
        }
    }

    val plugins = remember(installedPlugins) { installedPlugins.distinctBy { it.url } }
    // Bundled plugins keep working internally but are not shown anywhere.
    val userPlugins = remember(plugins) { plugins.filterNot { it.builtin } }
    val userVod = remember(userPlugins) { userPlugins.filterNot { PluginCatalogs.isLiveTvPlugin(it) } }
    val userLive = remember(userPlugins) { userPlugins.filter { PluginCatalogs.isLiveTvPlugin(it) } }
    val lists = remember(m3uPlaylists) { m3uPlaylists.distinctBy { it.url } }

    var remoteCommunity by remember { mutableStateOf(PluginCatalogs.cachedCommunityOrDefault()) }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        remoteCommunity = PluginCatalogs.loadCommunityCatalog()
    }

    val catalog = remember(remoteCommunity, ui.isTv) {
        remoteCommunity
            .filter { !it.pcOnly }
            .filter { !ui.isTv || it.tvEssential }
            .distinctBy { it.id }
            .sortedBy {
                val r = if (ui.isTv) it.recommendedRankTv else it.recommendedRankPhone
                if (r > 0) r else 999
            }
    }
    fun isRecommended(p: CommunityPlugin): Boolean =
        (if (ui.isTv) p.recommendedRankTv else p.recommendedRankPhone) > 0
    // Search + category chip applied first; the sections below only group what survives.
    val filtered = remember(catalog, catFilter, query) {
        val q = norm(query.trim())
        catalog.filter { p ->
            val catOk = when (catFilter) {
                "all" -> true
                "recomendados" -> isRecommended(p)
                else -> p.category == catFilter
            }
            catOk && (q.isEmpty() || norm(p.name).contains(q) || norm(p.description).contains(q))
        }
    }
    // Same shape as "Mis plugins": a few big sections, each with category sub-groups.
    // Every plugin appears once: recommended ones are not repeated in their category.
    val groups = remember(filtered, catFilter, ui.isTv) {
        val seen = HashSet<String>()
        buildList {
            if (catFilter == "all" || catFilter == "recomendados") {
                val rec = filtered.filter { isRecommended(it) && seen.add(it.url) }
                if (rec.isNotEmpty()) {
                    add(
                        CommunityGroup(
                            id = "recomendados",
                            title = if (ui.isTv) "Recomendados para tu TV" else "Recomendados para tu celular",
                            sub = "Las mejores fuentes seleccionadas para este aparato",
                            subs = listOf(CommunitySub("recomendados", "", rec)),
                        ),
                    )
                }
            }
            for (sec in CommunitySectionsDef) {
                val subs = sec.subs.mapNotNull { (subId, subTitle, match) ->
                    val list = filtered.filter { sec.match(it) && match(it) && seen.add(it.url) }
                    if (list.isEmpty()) null else CommunitySub(subId, subTitle, list)
                }
                if (subs.isNotEmpty()) add(CommunityGroup(sec.id, sec.title, sec.sub, subs))
            }
        }
    }
    // Hide categories that would always show an empty list on this device (e.g. TV-only catalog).
    val chipCategories = remember(catalog) {
        PluginCatalogs.PluginCategories.filter { (id, _) ->
            id == "all" || catalog.any { if (id == "recomendados") isRecommended(it) else it.category == id }
        }
    }
    val activeCatLabel = chipCategories.firstOrNull { it.first == catFilter }?.second ?: "Todas"

    fun isInstalled(item: CommunityPlugin): Boolean =
        if (item.kind == "m3u") {
            lists.any { it.url.equals(item.url, ignoreCase = true) }
        } else {
            val base = PluginCatalogs.stremioBaseFromUrl(item.url)
            plugins.any { PluginCatalogs.stremioBaseFromUrl(it.url) == base }
        }

    fun addCommunity(item: CommunityPlugin) {
        if (isInstalled(item) || item.url in busyUrls) return
        if (item.kind == "m3u") {
            onAddM3u(M3uPlaylist(item.id, item.name, item.url, item.description))
            onShowToast("Se agregó ${item.name}")
        } else {
            installFromUrl(item.url, item.name)
        }
    }

    @Composable
    fun CommunityCard(item: CommunityPlugin) {
        val installed = isInstalled(item)
        val installing = item.url in busyUrls
        PlCard(
            name = item.name,
            meta = if (item.kind == "m3u") "TV en vivo" else "Películas y series",
            description = item.description,
            icon = {
                PluginIcon(
                    id = item.id,
                    name = item.name,
                    url = item.url,
                    logo = item.logo,
                    kind = item.kind,
                    category = item.category,
                    hasStream = item.category == "directas" || item.category == "torrents",
                    hasCatalog = item.category == "catalogos",
                    hasSubtitles = item.category == "subtitulos",
                )
            },
            installed = installed,
            installing = installing,
            onClick = { addCommunity(item) },
        )
    }

    LazyVerticalGrid(
        columns = if (ui.isTv) GridCells.Fixed(3) else GridCells.Adaptive(160.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = contentPadding,
        modifier = modifier.fillMaxSize(),
    ) {
        fullItem("title") { SetPanelTitle("Fuentes") }
        fullItem("bar") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 8.dp),
            ) {
                SetSubTabs(
                    tabs = listOf(
                        "mine" to "Instalados (${userPlugins.size + lists.size})",
                        "community" to "Comunidad",
                    ),
                    selected = tab,
                    onSelect = { tab = it },
                )
                Spacer(Modifier.weight(1f))
                SetButton(
                    text = if (refreshing) "Actualizando…" else "Actualizar",
                    onClick = {
                        if (!refreshing) {
                            refreshing = true
                            scope.launch {
                                try {
                                    onRefreshSources?.invoke()
                                    remoteCommunity = PluginCatalogs.loadCommunityCatalog(force = true)
                                    onShowToast("Catálogo y fuentes actualizados")
                                } catch (_: Exception) {
                                    onShowToast("No se pudo actualizar el catálogo")
                                } finally {
                                    refreshing = false
                                }
                            }
                        }
                    },
                    primary = false,
                    icon = Icons.Rounded.Refresh,
                    height = 34.dp,
                    radius = 10.dp,
                    fontSize = 10.5f,
                )
                Spacer(Modifier.width(8.dp))
                SetButton(
                    text = "Agregar fuente",
                    onClick = { installDialogOpen = true },
                    primary = true,
                    icon = Icons.Rounded.Add,
                    height = 34.dp,
                    radius = 10.dp,
                    fontSize = 10.5f,
                )
            }
        }

        if (tab == "mine") {
            // "Mis plugins", split into "Películas y series" / "TV en vivo".
            fullItem("h_user") { SectionHead("Mis fuentes") }
            fullItem("h_user_vod") { SubHead("Películas y series") }
            if (userVod.isEmpty()) {
                fullItem("e_user_vod") { EmptyText("Sin fuentes de películas y series.") }
            }
            items(userVod, key = { "u_" + it.url }) { p ->
                val cardKey = "u_" + p.url
                InstalledCard(
                    plugin = p,
                    selected = selectedCardKey == cardKey,
                    returnFocus = returnFocusCardKey == cardKey,
                    onSelect = { selectedCardKey = cardKey },
                    onDeselect = { if (selectedCardKey == cardKey) selectedCardKey = null },
                    onConsumedReturnFocus = { if (returnFocusCardKey == cardKey) returnFocusCardKey = null },
                    onTogglePower = onSetPluginDisabled?.let { setter ->
                        {
                            val nextDisabled = !p.disabled
                            setter(p.url, nextDisabled)
                            onShowToast(p.name + if (nextDisabled) " sin usar" else " en uso")
                        }
                    },
                    onConfigure = { configPluginUrl = p.url },
                    onDelete = {
                        pendingRemoveTarget = p.name to {
                            onRemovePlugin(p.url)
                            onShowToast("Se eliminó ${p.name}")
                            if (selectedCardKey == cardKey) selectedCardKey = null
                        }
                    },
                )
            }
            fullItem("h_user_live") { SubHead("TV en vivo") }
            if (userLive.isEmpty() && lists.isEmpty()) {
                fullItem("e_user_live") { EmptyText("Sin listas ni fuentes de TV en vivo.") }
            }
            items(userLive, key = { "ul_" + it.url }) { p ->
                val cardKey = "ul_" + p.url
                InstalledCard(
                    plugin = p,
                    selected = selectedCardKey == cardKey,
                    returnFocus = returnFocusCardKey == cardKey,
                    onSelect = { selectedCardKey = cardKey },
                    onDeselect = { if (selectedCardKey == cardKey) selectedCardKey = null },
                    onConsumedReturnFocus = { if (returnFocusCardKey == cardKey) returnFocusCardKey = null },
                    onTogglePower = onSetPluginDisabled?.let { setter ->
                        {
                            val nextDisabled = !p.disabled
                            setter(p.url, nextDisabled)
                            onShowToast(p.name + if (nextDisabled) " sin usar" else " en uso")
                        }
                    },
                    onConfigure = { configPluginUrl = p.url },
                    onDelete = {
                        pendingRemoveTarget = p.name to {
                            onRemovePlugin(p.url)
                            onShowToast("Se eliminó ${p.name}")
                            if (selectedCardKey == cardKey) selectedCardKey = null
                        }
                    },
                )
            }
            items(lists, key = { "m_" + it.url }) { m3u ->
                val cardKey = "m_" + m3u.url
                SelectableInstalledCard(
                    name = m3u.name,
                    meta = "TV en vivo · Lista M3U · " + if (m3u.enabled) "En uso" else "Sin usar",
                    description = m3u.description.ifBlank { "Lista M3U agregada por enlace." },
                    icon = {
                        PluginIcon(
                            id = m3u.id,
                            name = m3u.name,
                            url = m3u.url,
                            kind = "m3u",
                            dimmed = !m3u.enabled,
                        )
                    },
                    dimmed = !m3u.enabled,
                    enabledState = m3u.enabled,
                    selected = selectedCardKey == cardKey,
                    returnFocus = returnFocusCardKey == cardKey,
                    onSelect = { selectedCardKey = cardKey },
                    onDeselect = { if (selectedCardKey == cardKey) selectedCardKey = null },
                    onConsumedReturnFocus = { if (returnFocusCardKey == cardKey) returnFocusCardKey = null },
                    onTogglePower = onSetM3uEnabled?.let { setter ->
                        {
                            val next = !m3u.enabled
                            setter(m3u.url, next)
                            onShowToast(if (next) "“${m3u.name}” activada" else "“${m3u.name}” desactivada")
                        }
                    },
                    onConfigure = { configM3uUrl = m3u.url },
                    onDelete = {
                        pendingRemoveTarget = m3u.name to {
                            onRemoveM3u(m3u.url)
                            onShowToast("Se eliminó ${m3u.name}")
                            if (selectedCardKey == cardKey) selectedCardKey = null
                        }
                    },
                )
            }
        } else {
            fullItem("tools") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SetTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "Buscar en la comunidad…",
                        modifier = Modifier.weight(1f),
                        leading = {
                            Icon(Icons.Rounded.Search, null, tint = SetColors.Text50, modifier = Modifier.size(13.dp))
                        },
                    )
                    CategorySelectButton(
                        label = activeCatLabel,
                        onClick = { catModalOpen = true },
                        modifier = Modifier.widthIn(min = 140.dp, max = 230.dp),
                    )
                }
            }
            if (groups.isEmpty()) {
                fullItem("none") { EmptyText("No hay fuentes con esa búsqueda.") }
            }
            // Same flat sections as PC: Recomendados, Películas y series, TV en vivo (no extra sub-headings).
            groups.forEach { g ->
                fullItem("cs_" + g.id) { SectionHead(g.title) }
                val flatItems = g.subs.flatMap { it.items }
                items(flatItems, key = { "c_" + g.id + "_" + it.id }) { item -> CommunityCard(item) }
            }
        }
    }

    if (catModalOpen) {
        PlModal(
            title = "Categoría",
            subtitle = "",
            onDismiss = { catModalOpen = false },
            footer = { SetButton("Cerrar", onClick = { catModalOpen = false }) },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                chipCategories.forEach { (id, label) ->
                    val active = catFilter == id
                    val interaction = remember { MutableInteractionSource() }
                    val focused by interaction.collectIsFocusedAsState()
                    val shape = RoundedCornerShape(8.dp)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .outerRing(focused, RoundedCornerShape(10.5.dp))
                            .clip(shape)
                            .background(if (active) OpenTvColors.fg(0.09f) else Color.Transparent)
                            .clickable(interactionSource = interaction, indication = null) {
                                catFilter = id
                                catModalOpen = false
                            }
                            .rememberFocus()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = label,
                            color = if (active) SetColors.Text else SetColors.Text70,
                            fontSize = tsp(10.5f),
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (active) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = null,
                                tint = SetColors.Text,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (installDialogOpen) {
        InstallPluginModal(
            onDismiss = { installDialogOpen = false },
            onSubmit = { url ->
                installDialogOpen = false
                installFromUrl(url)
            },
        )
    }

    pendingConfirmUrl?.let { url ->
        PlModal(
            title = "Instalar fuente",
            subtitle = "Un enlace externo quiere agregar esta fuente:",
            onDismiss = { pendingConfirmUrl = null },
            footer = {
                SetButton("Cancelar", onClick = { pendingConfirmUrl = null })
                SetButton("Instalar", onClick = {
                    pendingConfirmUrl = null
                    installFromUrl(url)
                }, primary = true)
            },
        ) {
            Text(url, color = SetColors.Text, fontSize = tsp(12f))
        }
    }

    configPluginUrl?.let { url ->
        val idx = userPlugins.indexOfFirst { it.url == url }
        val plugin = userPlugins.getOrNull(idx)
        if (plugin == null) {
            LaunchedEffect(url) { configPluginUrl = null }
        } else {
            PluginConfigModal(
                plugin = plugin,
                index = idx,
                total = userPlugins.size,
                stremio = stremio,
                sourcePrefs = sourcePrefs,
                onInstallPlugin = onInstallPlugin,
                onRemovePlugin = onRemovePlugin,
                onSetAllowLan = onSetAllowLan,
                onUpdateSourcePrefs = onUpdateSourcePrefs,
                onSetPluginDisabled = onSetPluginDisabled,
                onMovePlugin = onMovePlugin,
                onShowToast = onShowToast,
                onDismiss = { configPluginUrl = null },
            )
        }
    }

    configM3uUrl?.let { url ->
        val playlist = lists.firstOrNull { it.url == url }
        if (playlist == null) {
            LaunchedEffect(url) { configM3uUrl = null }
        } else {
            M3uConfigModal(
                playlist = playlist,
                onToggleEnabled = onSetM3uEnabled?.let { setter ->
                    {
                        val next = !playlist.enabled
                        setter(playlist.url, next)
                        onShowToast(if (next) "“${playlist.name}” activada" else "“${playlist.name}” desactivada")
                    }
                },
                onRemove = {
                    onRemoveM3u(playlist.url)
                    onShowToast("Se eliminó ${playlist.name}")
                    configM3uUrl = null
                },
                onDismiss = { configM3uUrl = null },
            )
        }
    }

    pendingRemoveTarget?.let { (targetName, onConfirm) ->
        val confirmFocus = remember { FocusRequester() }
        RequestFocusOnStart(confirmFocus)
        PlModal(
            title = "¿Eliminar $targetName?",
            subtitle = "Puedes volver a agregar esta fuente cuando quieras.",
            onDismiss = { pendingRemoveTarget = null },
            footer = {
                SetButton(
                    text = "Eliminar",
                    primary = true,
                    icon = Icons.Rounded.Delete,
                    modifier = Modifier.focusRequester(confirmFocus),
                    onClick = {
                        pendingRemoveTarget = null
                        onConfirm()
                    },
                )
                SetButton("Cancelar", onClick = { pendingRemoveTarget = null })
            },
        ) {}
    }
}

private fun LazyGridScope.fullItem(key: String, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = "full") { content() }
}

@Composable
private fun CategorySelectButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val inner = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .outerRing(focused, RoundedCornerShape(12.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .rememberFocus(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp * setBoost())
                .clip(inner)
                .background(if (focused) SetColors.MenuBorder else SetColors.TabTrack)
                .border(1.dp, OpenTvColors.fg(0.08f), inner)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = "Categoría",
                color = SetColors.Text42,
                fontSize = tsp(9f),
                maxLines = 1,
            )
            Text(
                text = label,
                color = SetColors.Text,
                fontSize = tsp(10f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = SetColors.Text50,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun SectionHead(title: String) {
    Text(
        text = title,
        color = SetColors.Text,
        fontSize = tsp(12f),
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 10.dp, bottom = 1.dp),
    )
}

/** Category sub-heading, styled identically to [SectionHead]. */
@Composable
private fun SubHead(title: String) = SectionHead(title)

@Composable
private fun EmptyText(text: String) {
    Text(text, color = SetColors.Text55, fontSize = tsp(10f), modifier = Modifier.padding(vertical = 6.dp))
}

private fun offersOf(p: InstalledPlugin): String {
    val parts = buildList {
        if (p.hasCatalog) add("Catálogo")
        if (p.hasLive || p.kind == "live-web") add("TV en vivo")
        if (p.hasStream || (p.kind == "kino-js" && !p.hasLive)) add("Fuentes")
        if (p.hasSubtitles) add("Subtítulos")
    }
    return parts.joinToString(", ")
}

private fun pluginDescription(p: InstalledPlugin): String {
    if (p.description.isNotBlank()) return p.description
    val parts = buildList {
        if (p.hasCatalog) add("filas de títulos")
        if (p.hasLive || p.kind == "live-web") add("transmisiones en vivo")
        if (p.hasStream || (p.kind == "kino-js" && !p.hasLive)) add("fuentes para reproducir")
        if (p.hasSubtitles) add("subtítulos")
    }
    if (parts.isEmpty()) return "Fuente compatible con Stremio."
    val text = if (parts.size > 1) parts.dropLast(1).joinToString(", ") + " y " + parts.last() else parts.first()
    return if (p.hasLive && !p.hasCatalog && !p.hasStream) "Da $text en TV en vivo." else "Da $text a películas y series."
}

private fun pluginMeta(p: InstalledPlugin): String {
    // Matches PC `PluginsScreen.tsx` subtitle: concise capability tags without redundant status text.
    val parts = buildList {
        if (p.hasCatalog) add("Catálogo")
        if (PluginCatalogs.isLiveTvPlugin(p)) add("TV en vivo")
        if (p.hasStream || (p.kind == "kino-js" && !p.hasLive)) add("Fuentes")
        if (p.hasSubtitles) add("Subtítulos")
        if (p.kind == "kino-js") add("Aislado")
    }
    return parts.joinToString(" · ").ifBlank { "Fuente" }
}

@Composable
private fun InstalledCard(
    plugin: InstalledPlugin,
    selected: Boolean,
    returnFocus: Boolean,
    onSelect: () -> Unit,
    onDeselect: () -> Unit,
    onConsumedReturnFocus: () -> Unit,
    onTogglePower: (() -> Unit)?,
    onConfigure: () -> Unit,
    onDelete: () -> Unit,
) {
    SelectableInstalledCard(
        name = plugin.name,
        meta = pluginMeta(plugin),
        description = pluginDescription(plugin),
        icon = {
            PluginIcon(
                id = plugin.id,
                name = plugin.name,
                url = plugin.url,
                logo = plugin.logo,
                kind = plugin.kind,
                hasStream = plugin.hasStream || plugin.kind == "kino-js",
                hasCatalog = plugin.hasCatalog,
                hasSubtitles = plugin.hasSubtitles,
                dimmed = plugin.disabled,
            )
        },
        dimmed = plugin.disabled,
        enabledState = !plugin.disabled,
        selected = selected,
        returnFocus = returnFocus,
        onSelect = onSelect,
        onDeselect = onDeselect,
        onConsumedReturnFocus = onConsumedReturnFocus,
        onTogglePower = if (plugin.builtin) null else onTogglePower,
        onConfigure = onConfigure,
        onDelete = onDelete,
    )
}

/**
 * Installed source card with two-step selection:
 * 1. Resting state (`selected == false`): the whole card is a single grid focus/tap target;
 *    the 3 round buttons (Activar/Desactivar, Configurar, Eliminar) are shown disabled/dimmed.
 * 2. Selected state (`selected == true`): pressing OK / tapping the card unlocks the 3 buttons
 *    so the user chooses which action to run without being forced into Configurar.
 */
@Composable
private fun SelectableInstalledCard(
    name: String,
    meta: String,
    description: String,
    icon: @Composable () -> Unit,
    dimmed: Boolean,
    enabledState: Boolean,
    selected: Boolean,
    returnFocus: Boolean,
    onSelect: () -> Unit,
    onDeselect: () -> Unit,
    onConsumedReturnFocus: () -> Unit,
    onTogglePower: (() -> Unit)?,
    onConfigure: () -> Unit,
    onDelete: () -> Unit,
) {
    val ui = LocalOpenTvUi.current
    val cardFocus = remember { FocusRequester() }
    val powerFocus = remember { FocusRequester() }
    val configFocus = remember { FocusRequester() }
    val deleteFocus = remember { FocusRequester() }

    val cardInteraction = remember { MutableInteractionSource() }
    val cardFocused by cardInteraction.collectIsFocusedAsState()

    val powerInteraction = remember { MutableInteractionSource() }
    val powerFocused by powerInteraction.collectIsFocusedAsState()
    val configInteraction = remember { MutableInteractionSource() }
    val configFocused by configInteraction.collectIsFocusedAsState()
    val deleteInteraction = remember { MutableInteractionSource() }
    val deleteFocused by deleteInteraction.collectIsFocusedAsState()

    val anyBtnFocused = powerFocused || configFocused || deleteFocused
    var enteredButtons by remember(selected) { mutableStateOf(false) }

    LaunchedEffect(selected) {
        if (selected && ui.isTv) {
            repeat(2) { withFrameNanos { } }
            val firstTarget = if (onTogglePower != null) powerFocus else configFocus
            runCatching { firstTarget.requestFocus() }
        }
    }

    LaunchedEffect(selected, anyBtnFocused) {
        if (!selected) return@LaunchedEffect
        if (anyBtnFocused) {
            enteredButtons = true
        } else if (enteredButtons && ui.isTv) {
            onDeselect()
        }
    }

    LaunchedEffect(selected, returnFocus) {
        if (!selected && returnFocus) {
            repeat(2) { withFrameNanos { } }
            runCatching { cardFocus.requestFocus() }
            onConsumedReturnFocus()
        }
    }

    val shape = RoundedCornerShape(14.dp)
    val activeMeta = when {
        !selected -> meta
        powerFocused -> if (enabledState) "Desactivar fuente" else "Activar fuente"
        configFocused -> "Configurar fuente"
        deleteFocused -> "Eliminar fuente"
        else -> meta
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                when {
                    selected -> if (OpenTvColors.isLight) OpenTvColors.CardSurface else Color(0xFF1B1B22)
                    cardFocused -> if (OpenTvColors.isLight) OpenTvColors.CardSurface else Color(0xFF17171D)
                    dimmed -> if (OpenTvColors.isLight) OpenTvColors.CardSurface else Color(0xFF121216)
                    else -> if (OpenTvColors.isLight) OpenTvColors.CardSurface else Color(0xFF141418)
                },
            )
            .border(
                width = if (selected || cardFocused) 2.dp else 1.dp,
                color = when {
                    selected -> Color.White
                    cardFocused -> Color.White
                    dimmed -> Color(0x40FF786E)
                    else -> OpenTvColors.fg(0.08f)
                },
                shape = shape,
            )
            .then(
                if (!selected) {
                    Modifier
                        .focusRequester(cardFocus)
                        .clickable(interactionSource = cardInteraction, indication = null, onClick = onSelect)
                } else {
                    Modifier.pointerInput(Unit) { detectTapGestures { onDeselect() } }
                },
            )
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
            icon()
            Spacer(Modifier.weight(1f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.alpha(if (selected) 1f else 0.88f),
            ) {
                if (onTogglePower != null) {
                    val activeGreen = Color(0xFF7EE2A8)
                    val bg = when {
                        selected && powerFocused -> if (enabledState) activeGreen else Color.White
                        enabledState -> activeGreen.copy(alpha = 0.18f)
                        else -> OpenTvColors.fg(0.06f)
                    }
                    val fg = when {
                        selected && powerFocused -> Color(0xFF0E0E11)
                        enabledState -> if (OpenTvColors.isLight) Color(0xFF15803D) else activeGreen
                        else -> SetColors.Text55
                    }
                    CardActionCircle(
                        icon = if (enabledState) Icons.Rounded.PowerSettingsNew else Icons.Rounded.PowerOff,
                        contentDescription = if (enabledState) "Desactivar" else "Activar",
                        bg = bg,
                        fg = fg,
                        borderColor = if (enabledState && !(selected && powerFocused)) activeGreen.copy(alpha = 0.45f) else OpenTvColors.fg(0.12f),
                        focused = selected && powerFocused,
                        enabled = selected,
                        focusRequester = powerFocus,
                        interactionSource = powerInteraction,
                        leftFocus = powerFocus,
                        rightFocus = configFocus,
                        onClick = onTogglePower,
                    )
                }
                CardActionCircle(
                    icon = Icons.Rounded.Settings,
                    contentDescription = "Configurar",
                    bg = if (selected && configFocused) Color.White else OpenTvColors.fg(0.08f),
                    fg = if (selected && configFocused) Color(0xFF0E0E11) else SetColors.Text70,
                    borderColor = OpenTvColors.fg(0.12f),
                    focused = selected && configFocused,
                    enabled = selected,
                    focusRequester = configFocus,
                    interactionSource = configInteraction,
                    leftFocus = if (onTogglePower != null) powerFocus else configFocus,
                    rightFocus = deleteFocus,
                    onClick = onConfigure,
                )
                CardActionCircle(
                    icon = Icons.Rounded.Delete,
                    contentDescription = "Eliminar",
                    bg = if (selected && deleteFocused) Color(0xFFE59A91) else OpenTvColors.fg(0.08f),
                    fg = if (selected && deleteFocused) Color(0xFF1A1212) else SetColors.Text70,
                    borderColor = OpenTvColors.fg(0.12f),
                    focused = selected && deleteFocused,
                    enabled = selected,
                    focusRequester = deleteFocus,
                    interactionSource = deleteInteraction,
                    leftFocus = configFocus,
                    rightFocus = deleteFocus,
                    onClick = onDelete,
                )
            }
        }
        Spacer(Modifier.height(11.dp))
        Column(Modifier.alpha(if (dimmed && !selected) 0.48f else 1f)) {
            Text(
                text = name,
                color = if (OpenTvColors.isLight) OpenTvColors.Content else Color(0xFFECEAE6),
                fontSize = tsp(12.5f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = activeMeta,
                color = if (selected && anyBtnFocused) SetColors.Text else SetColors.Text42,
                fontSize = tsp(8.5f),
                fontWeight = if (selected && anyBtnFocused) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = description,
                color = SetColors.Text55,
                fontSize = tsp(9f),
                lineHeight = tsp(12.5f),
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CardActionCircle(
    icon: ImageVector,
    contentDescription: String,
    bg: Color,
    fg: Color,
    borderColor: Color,
    focused: Boolean,
    enabled: Boolean,
    focusRequester: FocusRequester,
    interactionSource: MutableInteractionSource,
    leftFocus: FocusRequester,
    rightFocus: FocusRequester,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(28.dp)
            .graphicsLayer {
                if (focused) {
                    scaleX = 1.12f
                    scaleY = 1.12f
                }
            }
            .clip(CircleShape)
            .background(bg)
            .border(
                width = if (focused) 1.5.dp else 0.75.dp,
                color = if (focused) Color.White else borderColor,
                shape = CircleShape,
            )
            .then(
                if (enabled) {
                    Modifier
                        .focusRequester(focusRequester)
                        .focusProperties {
                            left = leftFocus
                            right = rightFocus
                        }
                        .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                } else {
                    Modifier
                },
            ),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = fg,
            modifier = Modifier.size(13.dp),
        )
    }
}

/**
 * Community source card aligned 1:1 with PC `PluginsScreen.tsx`:
 * 14dp radius, #141418 surface, 8% idle hairline, crisp white 2dp focus frame,
 * and PC-style circular Add/Installed button (green check when installed, white + on focus).
 */
@Composable
private fun PlCard(
    name: String,
    meta: String,
    description: String,
    icon: @Composable () -> Unit,
    installed: Boolean,
    installing: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    val installedGreen = Color(0xFF8FC7A5)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                when {
                    focused -> if (OpenTvColors.isLight) OpenTvColors.CardSurface else Color(0xFF17171D)
                    else -> if (OpenTvColors.isLight) OpenTvColors.CardSurface else Color(0xFF141418)
                },
            )
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Color.White else OpenTvColors.fg(0.08f),
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
            icon()
            Spacer(Modifier.weight(1f))
            val btnBg = when {
                installed -> installedGreen.copy(alpha = 0.12f)
                focused -> if (OpenTvColors.isLight) OpenTvColors.Content else Color(0xFFE9E7E2)
                else -> OpenTvColors.fg(0.09f)
            }
            val btnFg = when {
                installed -> if (OpenTvColors.isLight) Color(0xFF15803D) else installedGreen
                focused -> if (OpenTvColors.isLight) OpenTvColors.OnContent else Color(0xFF15151A)
                else -> if (OpenTvColors.isLight) OpenTvColors.Content else Color(0xFFDCD9D3)
            }
            val btnBorder = if (installed) installedGreen.copy(alpha = 0.28f) else Color.Transparent
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(btnBg)
                    .border(1.dp, btnBorder, CircleShape),
            ) {
                if (installing) {
                    CircularProgressIndicator(
                        color = btnFg,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (installed) Icons.Rounded.Check else Icons.Rounded.Add,
                        contentDescription = if (installed) "Instalado" else "Agregar",
                        tint = btnFg,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(11.dp))
        Column {
            Text(
                text = name,
                color = if (OpenTvColors.isLight) OpenTvColors.Content else Color(0xFFECEAE6),
                fontSize = tsp(12.5f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = meta,
                color = SetColors.Text42,
                fontSize = tsp(8.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = description,
                color = SetColors.Text55,
                fontSize = tsp(9f),
                lineHeight = tsp(12.5f),
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
