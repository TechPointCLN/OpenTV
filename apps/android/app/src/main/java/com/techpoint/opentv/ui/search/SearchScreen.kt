package com.techpoint.opentv.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techpoint.opentv.core.addons.MetaJson
import com.techpoint.opentv.core.addons.SectionContent
import com.techpoint.opentv.core.addons.StremioClient
import com.techpoint.opentv.core.model.InstalledPlugin
import com.techpoint.opentv.core.model.MediaItem
import com.techpoint.opentv.core.ranking.SourceRanker
import com.techpoint.opentv.service.RustServiceBridge
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.techpoint.opentv.ui.components.OpenTvChip
import com.techpoint.opentv.ui.components.OpenTvImage
import com.techpoint.opentv.ui.components.OpenTvPrimaryButton
import com.techpoint.opentv.ui.components.OpenTvRoundIconButton
import com.techpoint.opentv.ui.components.PickerSelect
import com.techpoint.opentv.ui.components.PosterCard
import com.techpoint.opentv.ui.theme.LocalOpenTvUi
import com.techpoint.opentv.ui.theme.OpenTvColors

private data class SearchPreset(
    val id: String,
    val label: String,
    val isTime: Boolean,
    val lists: List<String>,
    val matchGenres: List<String> = emptyList(),
)

private val SEARCH_PRESETS = listOf(
    SearchPreset("t_90", "≤ 90 min", true, listOf("cat:movie:short:90")),
    SearchPreset("t_120", "≤ 2 h", true, listOf("cat:movie:short:120")),
    SearchPreset("t_mini", "Miniseries", true, listOf("cat:tv:miniseries")),
    SearchPreset("g_action", "Acción", false, listOf("cat:movie:genre:28", "cat:tv:genre:10759"), listOf("acción", "action")),
    SearchPreset("g_adventure", "Aventura", false, listOf("cat:movie:genre:12", "cat:tv:genre:10759"), listOf("aventura", "adventure")),
    SearchPreset("g_comedy", "Comedia", false, listOf("cat:movie:genre:35", "cat:tv:genre:35"), listOf("comedia", "comedy")),
    SearchPreset("g_drama", "Drama", false, listOf("cat:movie:genre:18", "cat:tv:genre:18"), listOf("drama")),
    SearchPreset("g_romance", "Romance", false, listOf("cat:movie:genre:10749"), listOf("romance")),
    SearchPreset("g_horror", "Terror", false, listOf("cat:movie:genre:27"), listOf("terror", "horror")),
    SearchPreset("g_thriller", "Suspenso", false, listOf("cat:movie:genre:53"), listOf("suspenso", "suspense", "thriller")),
    SearchPreset("g_crime", "Crimen", false, listOf("cat:movie:genre:80", "cat:tv:genre:80"), listOf("crimen", "crime")),
    SearchPreset("g_mystery", "Misterio", false, listOf("cat:movie:genre:9648", "cat:tv:genre:9648"), listOf("misterio", "mystery")),
    SearchPreset("g_scifi", "Ciencia ficción", false, listOf("cat:movie:genre:878", "cat:tv:genre:10765"), listOf("ciencia ficción", "sci-fi", "science fiction")),
    SearchPreset("g_fantasy", "Fantasía", false, listOf("cat:movie:genre:14", "cat:tv:genre:10765"), listOf("fantasía", "fantasy")),
    SearchPreset("g_anim", "Animación", false, listOf("cat:movie:genre:16"), listOf("animación", "animation")),
    SearchPreset("g_anime", "Anime", false, listOf("anime:popular"), listOf("anime")),
    SearchPreset("g_family", "Familia", false, listOf("cat:movie:genre:10751"), listOf("familia", "family")),
    SearchPreset("g_doc", "Documental", false, listOf("cat:movie:genre:99", "cat:tv:genre:99"), listOf("documental", "documentary")),
    SearchPreset("g_war", "Bélica", false, listOf("cat:movie:genre:10752", "cat:tv:genre:10768"), listOf("bélica", "guerra", "war")),
    SearchPreset("g_western", "Western", false, listOf("cat:movie:genre:37", "cat:tv:genre:37"), listOf("western", "vaqueros")),
    SearchPreset("g_music", "Música", false, listOf("cat:movie:genre:10402"), listOf("música", "music")),
    SearchPreset("g_history", "Historia", false, listOf("cat:movie:genre:36"), listOf("historia", "history")),
)

private val KIDS_SEARCH_PRESETS = listOf(
    SearchPreset("k_movies", "Películas", false, listOf("kids-movies")),
    SearchPreset("k_series", "Series", false, listOf("kids-series")),
)

/**
 * Exact 1:1 visual replica of OpenTV v1 Search (`docs/screenshots/buscador.jpg`):
 * - Round back button + rounded search input + solid white `🔍 Buscar` pill button
 * - Result count + `Cuadrícula | Lista` segmented toggle
 * - Posters with Title + `Año · Película/Serie` cleanly beneath each card (or OpenTV TV mark when art missing).
 */
@Composable
fun SearchScreen(
    stremio: StremioClient,
    plugins: List<InstalledPlugin>,
    recentSearches: List<String>,
    kidsOnly: Boolean,
    onAddRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onOpenDetail: (MediaItem) -> Unit,
    onBack: () -> Unit,
) {
    val ui = LocalOpenTvUi.current
    val keyboard = LocalSoftwareKeyboardController.current
    var query by rememberSaveable { mutableStateOf("") }
    // What was last searched: the search runs only on "Buscar" (or a recent search), never
    // while typing.
    var submitted by rememberSaveable { mutableStateOf("") }
    var searchNonce by remember { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableStateOf("all") }
    var genreFilter by rememberSaveable { mutableStateOf("all") }
    var timeFilter by rememberSaveable { mutableStateOf("all") }
    var listMode by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var presetResults by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var popular by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loadingPreset by remember { mutableStateOf(false) }
    val activeGenre = remember(genreFilter) { SEARCH_PRESETS.firstOrNull { !it.isTime && it.id == genreFilter } }
    val activeTime = remember(timeFilter) { SEARCH_PRESETS.firstOrNull { it.isTime && it.id == timeFilter } }
    val anyFilter = filter != "all" || genreFilter != "all" || timeFilter != "all"

    LaunchedEffect(kidsOnly) {
        val lists = if (kidsOnly) {
            listOf(SectionContent.KIDS_MOVIES_POPULAR, SectionContent.KIDS_TV_POPULAR)
        } else {
            listOf("cat:movie:trending", "cat:tv:trending")
        }
        popular = coroutineScope {
            lists.map { list ->
                async {
                    runCatching {
                        val res = RustServiceBridge.callRpc("tmdb", buildJsonObject { put("list", list) })
                        MetaJson.arr(res["items"]).mapNotNull { el ->
                            (el as? JsonObject)?.let { SectionContent.kidsTmdbItem(it, "Popular") }
                        }
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten().distinctBy { it.id }.take(12)
        }
    }

    LaunchedEffect(submitted, filter, activeGenre, activeTime, kidsOnly) {
        if (submitted.length >= 2 || !anyFilter) {
            loadingPreset = false
            if (!anyFilter) presetResults = emptyList()
            return@LaunchedEffect
        }
        val lists = buildList {
            if (kidsOnly) {
                if (filter == "movie") add("kids-movies")
                else if (filter == "series") add("kids-series")
            } else if (activeGenre != null && activeTime != null) {
                val movieId = activeGenre.lists.firstOrNull { it.startsWith("cat:movie:genre:") }?.split(":")?.getOrNull(3)
                val tvId = activeGenre.lists.firstOrNull { it.startsWith("cat:tv:genre:") }?.split(":")?.getOrNull(3)
                when {
                    activeTime.id == "t_90" && movieId != null && filter != "series" && filter != "anime" ->
                        add("cat:movie:genre:$movieId:short:90")
                    activeTime.id == "t_120" && movieId != null && filter != "series" && filter != "anime" ->
                        add("cat:movie:genre:$movieId:short:120")
                    activeTime.id == "t_mini" && tvId != null && filter != "movie" && filter != "anime" ->
                        add("cat:tv:genre:$tvId:miniseries")
                }
            } else if (activeGenre != null) {
                for (l in activeGenre.lists) {
                    if (filter == "movie" && l.startsWith("cat:tv:")) continue
                    if (filter == "series" && l.startsWith("cat:movie:")) continue
                    add(l)
                }
            } else if (activeTime != null) {
                for (l in activeTime.lists) {
                    if (filter == "movie" && l.startsWith("cat:tv:")) continue
                    if (filter == "series" && l.startsWith("cat:movie:")) continue
                    add(l)
                }
            } else {
                when (filter) {
                    "movie" -> add("cat:movie:popular")
                    "series" -> add("cat:tv:popular")
                    "anime" -> add("anime:popular")
                }
            }
        }
        if (lists.isEmpty()) {
            presetResults = emptyList()
            loadingPreset = false
            return@LaunchedEffect
        }
        loadingPreset = true
        presetResults = coroutineScope {
            val label = listOfNotNull(activeGenre?.label, activeTime?.label).joinToString(" · ")
            lists.map { list ->
                async {
                    runCatching {
                        val res = RustServiceBridge.callRpc("tmdb", buildJsonObject { put("list", list) })
                        val isAnime = list.startsWith("anime:")
                        MetaJson.arr(res["items"]).mapNotNull { el ->
                            (el as? JsonObject)?.let { SectionContent.kidsTmdbItem(it, label, anime = isAnime) }
                        }
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten().distinctBy { it.id }
        }
        loadingPreset = false
    }

    fun submit(text: String) {
        val clean = text.trim()
        if (clean.length < 2) return
        query = clean
        submitted = clean
        searchNonce++
        keyboard?.hide()
        onAddRecent(clean)
    }

    val typeOptions = remember(kidsOnly) {
        buildList {
            add(SourceRanker.PickerOption("all", "Todo", -1))
            add(SourceRanker.PickerOption("movie", "Películas", -1))
            add(SourceRanker.PickerOption("series", "Series", -1))
            if (!kidsOnly) add(SourceRanker.PickerOption("anime", "Anime", -1))
        }
    }
    val genreOptions = remember {
        buildList {
            add(SourceRanker.PickerOption("all", "Todos", -1))
            SEARCH_PRESETS.filter { !it.isTime }.forEach { add(SourceRanker.PickerOption(it.id, it.label, -1)) }
        }
    }
    val timeOptions = remember {
        buildList {
            add(SourceRanker.PickerOption("all", "Todas", -1))
            SEARCH_PRESETS.filter { it.isTime }.forEach { add(SourceRanker.PickerOption(it.id, it.label, -1)) }
        }
    }
    val selectedGenre = if (!kidsOnly) genreFilter else "all"
    val selectedTime = if (!kidsOnly) timeFilter else "all"

    fun handleTypeChange(next: String) {
        filter = next
    }

    fun handleGenreChange(id: String) {
        genreFilter = id
    }

    fun handleTimeChange(id: String) {
        timeFilter = id
    }

    fun clearFilters() {
        filter = "all"
        genreFilter = "all"
        timeFilter = "all"
    }

    fun changeQuery(text: String) {
        query = text
        if (text.isBlank()) submitted = ""
    }

    LaunchedEffect(submitted, searchNonce, kidsOnly) {
        val clean = submitted
        if (clean.length < 2) {
            results = emptyList()
            loading = false
            return@LaunchedEffect
        }
        results = emptyList()
        loading = true
        results = stremio.search(clean, plugins, kidsOnly = kidsOnly)
        loading = false
    }

    val showingResults = submitted.length >= 2 || anyFilter
    val isBusy = if (submitted.length >= 2) loading else loadingPreset

    val filtered = remember(results, presetResults, filter, activeGenre, activeTime, submitted) {
        var base = if (submitted.length >= 2) results else presetResults
        if (submitted.length >= 2 && activeGenre != null && activeGenre.matchGenres.isNotEmpty()) {
            base = if (activeGenre.id == "g_anime") {
                base.filter { it.isAnime || it.type == "anime" }
            } else {
                base.filter { r -> r.genres.any { g -> activeGenre.matchGenres.any { n -> g.contains(n, ignoreCase = true) } } }
            }
        }
        if (submitted.length >= 2 && activeTime != null) {
            base = if (activeTime.id == "t_mini") {
                base.filter { it.type == "series" }
            } else {
                val maxMin = if (activeTime.id == "t_90") 90 else 120
                base.filter { r ->
                    if (r.type != "movie") return@filter false
                    val m = Regex("""(\d+)\s*min""", RegexOption.IGNORE_CASE).find(r.duration)
                    m == null || (m.groupValues[1].toIntOrNull() ?: 0) <= maxMin
                }
            }
        }
        when (filter) {
            "movie" -> base.filter { it.type == "movie" }
            "series" -> base.filter { it.type == "series" && !it.isAnime }
            "anime" -> base.filter { it.isAnime || it.type == "anime" }
            else -> base
        }
    }

    val filterSummary = listOfNotNull(
        typeOptions.firstOrNull { it.value == filter && filter != "all" }?.label,
        activeGenre?.label,
        activeTime?.label,
    ).joinToString(" · ").ifBlank { null }

    if (ui.isTv) {
        SearchTvLayout(
            query = query,
            submittedQuery = submitted,
            showingResults = showingResults,
            onQueryChange = ::changeQuery,
            onSubmit = ::submit,
            results = filtered,
            loading = isBusy,
            typeOptions = typeOptions,
            genreOptions = if (kidsOnly) emptyList() else genreOptions,
            timeOptions = if (kidsOnly) emptyList() else timeOptions,
            selectedType = filter,
            selectedGenre = selectedGenre,
            selectedTime = selectedTime,
            anyFilter = anyFilter,
            activePresetLabel = filterSummary,
            onSelectType = ::handleTypeChange,
            onSelectGenre = ::handleGenreChange,
            onSelectTime = ::handleTimeChange,
            onClearFilters = ::clearFilters,
            popular = popular,
            onOpenDetail = onOpenDetail,
        )
        return
    }

    val hPad = if (ui.isTv) 44.dp else 16.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OpenTvColors.BgCanvas)
            .statusBarsPadding()
            .padding(horizontal = hPad, vertical = 14.dp),
    ) {
        // Exact `buscador.jpg` top search bar + white "Buscar" button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OpenTvRoundIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", onBack, size = 40.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(OpenTvColors.GlassFill)
                    .border(1.dp, OpenTvColors.GlassBorderStrong, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp),
            ) {
                Icon(Icons.Rounded.Search, null, tint = OpenTvColors.TextMuted, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("Buscar películas, series o anime…", color = OpenTvColors.TextMuted, fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = ::changeQuery,
                        singleLine = true,
                        textStyle = TextStyle(color = OpenTvColors.Content, fontSize = 15.sp),
                        cursorBrush = SolidColor(ui.accent.color),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit(query) }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Borrar",
                        tint = OpenTvColors.TextSecondary,
                        modifier = Modifier.size(19.dp).clickable { changeQuery("") },
                    )
                }
            }
            OpenTvPrimaryButton(
                text = "Buscar",
                icon = Icons.Rounded.Search,
                onClick = { submit(query) },
            )
        }

        Spacer(Modifier.height(10.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "sel_type") {
                PickerSelect("Tipo", filter, typeOptions, ::handleTypeChange)
            }
            if (!kidsOnly) {
                item(key = "sel_genre") {
                    PickerSelect("Género", selectedGenre, genreOptions, ::handleGenreChange)
                }
                item(key = "sel_time") {
                    PickerSelect("Duración", selectedTime, timeOptions, ::handleTimeChange)
                }
            }
            if (anyFilter) {
                item(key = "sel_clear") {
                    OpenTvChip(label = "Quitar filtros", selected = false, onClick = ::clearFilters)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = OpenTvColors.SubtleDivider)
        Spacer(Modifier.height(12.dp))

        if (!showingResults) {
            if (popular.isNotEmpty()) {
                Text(
                    text = "Búsqueda popular",
                    style = MaterialTheme.typography.titleMedium,
                    color = OpenTvColors.Content,
                )
                Spacer(Modifier.height(10.dp))
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 112.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(bottom = 36.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(popular, key = { it.id }) { item ->
                        PosterCard(
                            item = item,
                            onClick = { onOpenDetail(item) },
                        )
                    }
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Escribe un título en español o en su idioma original y pulsa Buscar",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        } else {
            // Results bar: count + filters + Cuadrícula / Lista toggle (`buscador.jpg`)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (isBusy && filtered.isEmpty()) "Buscando…" else "${filtered.size} resultados" + (filterSummary?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.titleMedium,
                    color = OpenTvColors.TextSecondary,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(OpenTvColors.GlassFill)
                        .border(1.dp, OpenTvColors.GlassBorder, RoundedCornerShape(999.dp))
                        .padding(3.dp),
                ) {
                    ViewModePill("Cuadrícula", Icons.Rounded.GridView, !listMode) { listMode = false }
                    ViewModePill("Lista", Icons.AutoMirrored.Rounded.ViewList, listMode) { listMode = true }
                }
            }

            Spacer(Modifier.height(14.dp))

            if (isBusy && filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ui.accent.color, strokeWidth = 3.dp)
                }
            } else if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Sin resultados para \"$submitted\"", style = MaterialTheme.typography.bodyLarge)
                }
            } else if (!listMode) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = if (ui.isTv) 136.dp else 108.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { it.id }) { item ->
                        PosterCard(
                            item = item,
                            showCaptionBelow = true,
                            showMetaBelow = true,
                            onClick = {
                                onOpenDetail(item)
                            },
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { it.id }) { item ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(OpenTvColors.GlassFill)
                                .border(1.dp, OpenTvColors.GlassBorder, RoundedCornerShape(14.dp))
                                .clickable {
                                    onOpenDetail(item)
                                }
                                .padding(10.dp),
                        ) {
                            OpenTvImage(
                                url = item.poster.ifBlank { item.backdrop },
                                contentDescription = item.title,
                                targetWidthPx = 140,
                                modifier = Modifier.size(width = 52.dp, height = 74.dp).clip(RoundedCornerShape(8.dp)),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val kind = if (item.isAnime) "Anime" else if (item.isSeries) "Serie" else "Película"
                                Text(
                                    listOf(item.year.takeIf { it.isNotBlank() && it != "—" }, kind, item.score.takeIf { it.isNotBlank() && it != "—" }?.let { "★ $it" })
                                        .filterNotNull()
                                        .joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                if (item.synopsis.isNotBlank()) {
                                    Text(item.synopsis, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewModePill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val ui = LocalOpenTvUi.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) ui.accent.color else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Icon(icon, null, tint = if (selected) ui.accent.onAccent else OpenTvColors.TextMuted, modifier = Modifier.size(14.dp))
        Text(
            text = label,
            color = if (selected) ui.accent.onAccent else OpenTvColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
