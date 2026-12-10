package com.techpoint.opentv.ui.detail

import com.techpoint.opentv.ui.components.formatDurationEs
import com.techpoint.opentv.ui.components.genreEs
import com.techpoint.opentv.ui.components.stableFocusRequester
import com.techpoint.opentv.ui.components.TvCenteredRowScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techpoint.opentv.core.model.Episode
import com.techpoint.opentv.core.model.ResumeTarget
import androidx.compose.ui.text.font.FontStyle
import com.techpoint.opentv.ui.components.EpisodeThumb
import com.techpoint.opentv.core.model.hasOverview
import com.techpoint.opentv.core.model.displayOverview
import com.techpoint.opentv.core.model.displayTitle
import com.techpoint.opentv.core.model.MediaItem
import com.techpoint.opentv.core.model.TitleDetail
import com.techpoint.opentv.core.model.WatchProgress
import com.techpoint.opentv.ui.components.OpenTvImage
import com.techpoint.opentv.ui.settings.SetColors
import com.techpoint.opentv.ui.settings.SetSegButton
import com.techpoint.opentv.ui.settings.tsp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.techpoint.opentv.ui.theme.LocalOpenTvUi
import com.techpoint.opentv.ui.theme.OpenTvColors
import com.techpoint.opentv.ui.theme.V1Icons
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

// v1 TV detail draws a 1920x1080 canvas; 1 v1 px = 0.5 dp here.
private val TvBg: Color @Composable @ReadOnlyComposable get() = OpenTvColors.BgCanvas
private val TvPillFill: Color @Composable @ReadOnlyComposable get() = OpenTvColors.fg(0.129f) // white @ 13%
private val TvPillShape = RoundedCornerShape(percent = 50)
private val TvSeasonShape = RoundedCornerShape(9.dp)
private val TvThumbShape = RoundedCornerShape(10.dp)
private val TvSidePad = 60.dp

/** TMDB serves w1280 in the catalog; the TV backdrop uses the 1920 rendition. */
internal fun hdBackdropUrl(url: String): String =
    url.replace(Regex("^(https://image\\.tmdb\\.org/t/p/)w\\d+/", RegexOption.IGNORE_CASE), "$1w1920/")

/**
 * OpenTV v1 TV-mode detail ("ficha"): a static screen with the title art on the
 * right blended into the canvas, text + action buttons on the left, and one lower
 * section at a time (episodes, then Recomendaciones when pressing Down).
 * No on-screen back button: the remote's Back pops the route.
 */
@Composable
internal fun DetailTvContent(
    detail: TitleDetail,
    loadingMeta: Boolean,
    selectedSeason: Int,
    seasonEpisodes: List<Episode>,
    watchProgress: List<WatchProgress>,
    hasSourcePlugins: Boolean,
    inMyList: Boolean,
    isFavorite: Boolean,
    playLabel: String,
    /** Saved progress of what "Reanudar" plays (0 = none): thin bar under the label. */
    resumeProgress: Float = 0f,
    /** Episode "Reanudar" plays: the row starts on it and marks it. */
    resumeTarget: ResumeTarget? = null,
    onSelectSeason: (Int) -> Unit,
    onPlay: () -> Unit,
    onPickSource: () -> Unit,
    onPlayEpisode: (Episode) -> Unit,
    onPickEpisodeSource: (Episode) -> Unit,
    onToggleMyList: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShowToast: (String) -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenRelated: (MediaItem) -> Unit,
) {
    val item = detail.item
    val isSeries = detail.seasons.isNotEmpty()
    val related = remember(detail.related) { detail.related.distinctBy { it.id } }

    val playFocus = remember { FocusRequester() }
    val epFocus = remember { FocusRequester() }
    val relFocus = remember { FocusRequester() }
    val seasonFocus = remember { FocusRequester() }

    var lastEpIndex by remember(item.id) { mutableIntStateOf(0) }
    var lastRelIndex by remember(item.id) { mutableIntStateOf(0) }
    val epListState = rememberLazyListState()
    val relListState = rememberLazyListState()

    // A newly opened ficha always starts "Quizás te guste" on its first poster.
    LaunchedEffect(item.id) {
        runCatching { relListState.scrollToItem(0) }
    }

    // Initial focus on "Reproducir" (or "Ir a Plugins") once the first frame is laid out.
    LaunchedEffect(item.id) {
        withFrameNanos { }
        runCatching { playFocus.requestFocus() }
    }

    // The row starts on the resume episode (OK on "Reanudar" still plays it; Down lands on its card).
    LaunchedEffect(selectedSeason, seasonEpisodes, resumeTarget) {
        val target = resumeTarget?.episode
        val targetInSeason = target != null && target.season == selectedSeason
        val idx = if (targetInSeason) {
            seasonEpisodes.indexOfFirst { it.number == target?.number }.coerceAtLeast(0)
        } else 0
        lastEpIndex = idx
        runCatching { epListState.scrollToItem(idx) }
        // Only "Seguir viendo" focuses a concrete episode. A normal ficha keeps the
        // initial focus on Reproducir and the episode row starts at episode 1.
        if (targetInSeason) {
            epFocus.focusSoon(frames = 6)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TvBg),
    ) {
        if (LocalOpenTvUi.current.liteMode) {
            // Lite mode: the poster (same small file as the home cards) instead of the backdrop.
            val posterShape = RoundedCornerShape(12.dp)
            OpenTvImage(
                url = item.poster.ifBlank { item.backdrop },
                contentDescription = null,
                targetWidthPx = 280,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 28.dp, end = TvSidePad)
                    .width(134.dp)
                    .aspectRatio(2f / 3f)
                    .clip(posterShape)
                    .border(1.dp, OpenTvColors.fg(0.102f), posterShape),
            )
        } else Box(
            // Title art, top-right, square corners, blended into the canvas.
            modifier = Modifier
                .align(Alignment.TopEnd)
                .width(630.dp)
                .height(354.5.dp),
        ) {
            OpenTvImage(
                url = hdBackdropUrl(item.backdrop.ifBlank { item.poster }),
                contentDescription = null,
                targetWidthPx = 1920,
                modifier = Modifier.fillMaxSize(),
            )
            val detailBg = TvBg
            val hScrim = remember(detailBg) {
                Brush.horizontalGradient(
                    0f to detailBg,
                    0.22f to detailBg.copy(alpha = 0.86f),
                    0.52f to detailBg.copy(alpha = 0.3f),
                    0.78f to detailBg.copy(alpha = 0f),
                )
            }
            val vScrim = remember(detailBg) {
                Brush.verticalGradient(
                    0f to detailBg.copy(alpha = 0f),
                    0.45f to detailBg.copy(alpha = 0f),
                    0.76f to detailBg.copy(alpha = 0.65f),
                    1f to detailBg,
                )
            }
            Box(Modifier.fillMaxSize().background(hScrim))
            Box(Modifier.fillMaxSize().background(vScrim))
        }

        // Text block: x=60, width 490, bottom-anchored so title + score, inline meta/genres, and SINOPSIS breathe.
        Box(
            contentAlignment = Alignment.BottomStart,
            modifier = Modifier
                .offset(x = TvSidePad)
                .width(490.dp)
                .height(216.dp),
        ) {
            TvInfoBlock(item = item, seasonsCount = detail.seasons.size)
        }

        // Action bar at y=228, same order as PC (`DetailScreen.tsx`):
        // [▶ Reproducir] [☰ Fuentes] | [♡] [🔖]  (no Descargar on TV).
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .offset(x = TvSidePad, y = 228.dp)
                .height(46.dp),
        ) {
            if (hasSourcePlugins) {
                TvPlayButton(
                    label = playLabel,
                    progress = resumeProgress,
                    onPlay = onPlay,
                    playModifier = Modifier.focusRequester(playFocus),
                )
                TvGlassButton(
                    label = "Buscar fuentes",
                    icon = Icons.Rounded.FilterList,
                    onClick = onPickSource,
                )
            } else {
                Text(
                    text = "Para reproducir, agrega una fuente.",
                    fontSize = 11.5.sp,
                    color = OpenTvColors.TextMuted,
                    maxLines = 1,
                )
                TvActionButton(
                    label = "Ir a Fuentes",
                    onClick = onOpenPlugins,
                    modifier = Modifier.focusRequester(playFocus),
                )
            }
            // Thin separator between "watch" and "mine".
            Box(
                Modifier
                    .padding(horizontal = 3.dp)
                    .width(1.dp)
                    .height(22.dp)
                    .background(OpenTvColors.fg(0.18f)),
            )
            TvGlassButton(
                icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (isFavorite) "Quitar de favoritos" else "Añadir a favoritos",
                active = isFavorite,
                onClick = onToggleFavorite,
            )
            TvGlassButton(
                icon = if (inMyList) Icons.Rounded.Bookmark else V1Icons.MyListAdd,
                contentDescription = if (inMyList) "Quitar de Mi lista" else "Añadir a Mi lista",
                active = inMyList,
                onClick = onToggleMyList,
            )
        }

        // Lower area: right under the action bar, taking the rest of the screen and scrolling
        // vertically. Every episode and related poster stays fully visible even when focused/scaled.
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(top = 282.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp),
        ) {
            if (isSeries) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Header: section title + season selector.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .padding(start = TvSidePad)
                            .height(34.dp),
                    ) {
                        Text(
                            text = "Episodios",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = OpenTvColors.Content,
                        )
                        TvSeasonSelect(
                            seasons = detail.seasons,
                            selectedSeason = selectedSeason,
                            buttonFocus = seasonFocus,
                            onSelect = onSelectSeason,
                        )
                    }

                    if (seasonEpisodes.isEmpty() && loadingMeta) {
                        TvLoading()
                    } else {
                        val focusIndex = lastEpIndex.coerceIn(0, (seasonEpisodes.size - 1).coerceAtLeast(0))
                        // Focused card stays centred; ← walks back to the first one.
                        TvCenteredRowScope { LazyRow(
                            state = epListState,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(start = TvSidePad, end = TvSidePad + 48.dp, top = 6.dp, bottom = 6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            itemsIndexed(seasonEpisodes, key = { _, ep -> ep.id }) { index, ep ->
                                val epProgress = watchProgress.firstOrNull {
                                    it.itemId == item.id && it.season == ep.season && it.episode == ep.number
                                }
                                TvEpisodeCard(
                                    episode = ep,
                                    progress = epProgress?.progress ?: 0f,
                                    badge = resumeBadge(resumeTarget, ep),
                                    fallbackThumb = item.backdrop.ifBlank { item.poster },
                                    onPlay = { onPlayEpisode(ep) },
                                    onPickSource = { onPickEpisodeSource(ep) },
                                    modifier = Modifier
                                        .stableFocusRequester(index == focusIndex, epFocus)
                                        .onFocusChanged { if (it.isFocused) lastEpIndex = index },
                                )
                            }
                        } }
                    }
                }
            }

            if (related.isNotEmpty()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    // Extra gap so the heading stays below the fold until the user scrolls down.
                    modifier = Modifier.padding(top = 24.dp),
                ) {
                    Text(
                        text = "Quizás te guste",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = OpenTvColors.Content,
                        modifier = Modifier
                            .padding(start = TvSidePad)
                            .height(34.dp),
                    )
                    val focusIndex = lastRelIndex.coerceIn(0, (related.size - 1).coerceAtLeast(0))
                    TvCenteredRowScope { LazyRow(
                        state = relListState,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(horizontal = TvSidePad, vertical = 10.dp),
                    ) {
                        itemsIndexed(related, key = { _, rel -> rel.id }) { index, rel ->
                            TvRelatedPoster(
                                item = rel,
                                onClick = { onOpenRelated(rel) },
                                modifier = Modifier
                                    .stableFocusRequester(index == focusIndex, relFocus)
                                    .onFocusChanged { if (it.isFocused) lastRelIndex = index },
                            )
                        }
                    } }
                }
            } else if (loadingMeta && !isSeries) {
                Box(Modifier.padding(top = 2.dp)) { TvLoading() }
            }
        }
    }
}

@Composable
private fun TvLoading() {
    val ui = LocalOpenTvUi.current
    Box(Modifier.padding(start = TvSidePad)) {
        CircularProgressIndicator(
            color = ui.accent.color,
            strokeWidth = 2.dp,
            modifier = Modifier.size(22.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvInfoBlock(item: MediaItem, seasonsCount: Int) {
    var synopsisOpen by remember(item.id) { mutableStateOf(false) }
    var synopsisWasOpen by remember(item.id) { mutableStateOf(false) }
    var synopsisTruncated by remember(item.id) { mutableStateOf(false) }
    val readMoreFocus = remember { FocusRequester() }

    LaunchedEffect(synopsisOpen) {
        if (!synopsisOpen && synopsisWasOpen) {
            synopsisWasOpen = false
            readMoreFocus.focusSoon()
        }
    }
    if (synopsisOpen) {
        TvSynopsisDialog(
            item = item,
            seasonsCount = seasonsCount,
            onClose = { synopsisOpen = false },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val titleSize = when {
            item.title.length > 40 -> 21.sp
            item.title.length > 22 -> 25.sp
            else -> 32.sp
        }
        val hasScore = item.score.isNotBlank() && !Regex("""^[\s—–-]*$""").matches(item.score)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = item.title,
                style = TextStyle(
                    fontSize = titleSize,
                    lineHeight = titleSize * 1.12f,
                    fontWeight = FontWeight.Bold,
                    color = OpenTvColors.Content,
                    shadow = Shadow(color = if (OpenTvColors.isLight) Color.Transparent else Color(0x8C000000), offset = Offset(0f, 2f), blurRadius = 18f),
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (hasScore) {
                Box(
                    modifier = Modifier
                        .clip(TvPillShape)
                        .background(OpenTvColors.fg(0.13f))
                        .padding(horizontal = 9.dp, vertical = 3.5.dp),
                ) {
                    Text(
                        text = "★ ${item.score}",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = OpenTvColors.Content,
                        maxLines = 1,
                    )
                }
            }
        }

        val isSeriesLike = seasonsCount > 0 || item.type == "series" || item.type == "anime"
        val meta = buildList {
            if (item.year.isNotBlank() && item.year != "—") add(item.year)
            if (!isSeriesLike) {
                val dur = formatDurationEs(item.duration)
                if (dur.isNotBlank()) add(dur)
            }
            if (isSeriesLike && seasonsCount > 0) add("$seasonsCount ${if (seasonsCount == 1) "temporada" else "temporadas"}")
        }
        val displayGenres = remember(item.genres) { item.genres.map(::genreEs).filter { it.isNotBlank() }.distinct().take(3) }
        // Inline meta + category chips on the same row, matching PC `DetailScreen.tsx`.
        if (meta.isNotEmpty() || displayGenres.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta.joinToString(" · "),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = OpenTvColors.fg(0.702f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterVertically).padding(end = 2.dp),
                    )
                }
                displayGenres.forEach { g ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(TvPillShape)
                            .background(OpenTvColors.fg(0.102f))
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(g, fontSize = 10.5.sp, color = OpenTvColors.fg(0.8f), maxLines = 1)
                    }
                }
            }
        }

        if (item.synopsis.isNotBlank()) {
            Spacer(Modifier.height(1.dp))
            Text(
                text = "SINOPSIS",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp,
                color = OpenTvColors.fg(0.45f),
            )
            Text(
                text = item.synopsis,
                fontSize = 12.5.sp,
                lineHeight = 17.5.sp,
                color = OpenTvColors.fg(0.82f), // white @ 82%
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                // "Leer más" only when the two lines actually cut the synopsis.
                onTextLayout = { layout ->
                    if (synopsisTruncated != layout.hasVisualOverflow) {
                        synopsisTruncated = layout.hasVisualOverflow
                    }
                },
            )
            if (synopsisTruncated || item.director.isNotBlank() || item.cast.isNotEmpty() || item.synopsis.isNotBlank()) {
                TvReadMoreButton(
                    text = "Más detalles",
                    modifier = Modifier.focusRequester(readMoreFocus),
                    onClick = {
                        synopsisWasOpen = true
                        synopsisOpen = true
                    },
                )
            }
        }
    }
}

/** Small "Leer más" pill: crisp white focus frame, no solid white fill. */
@Composable
private fun TvReadMoreButton(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(24.dp)
            .clip(TvSeasonShape)
            .background(OpenTvColors.fg(if (focused) 0.22f else 0.129f))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) OpenTvColors.FocusRing else OpenTvColors.fg(0.20f),
                shape = TvSeasonShape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp),
    ) {
        Text(
            text = text,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = OpenTvColors.Content,
            maxLines = 1,
        )
    }
}

/** Full title details in a TV-friendly dialog: metadata, genres, credits & synopsis. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvSynopsisDialog(item: MediaItem, seasonsCount: Int, onClose: () -> Unit) {
    val closeFocus = remember { FocusRequester() }
    // A dialog window needs a few more frames than an in-screen node before it can take focus.
    LaunchedEffect(Unit) { closeFocus.focusSoon(frames = 20) }
    val hasScore = item.score.isNotBlank() && !Regex("""^[\s—–-]*$""").matches(item.score)
    val kindLabel = when {
        item.isAnime || item.type == "anime" -> "Anime"
        item.isSeries -> "Serie"
        else -> "Película"
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().background(Color(0xB3000000)),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .width(680.dp)
                    .heightIn(max = 500.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(OpenTvColors.Sheet)
                    .border(1.dp, OpenTvColors.GlassBorderStrong, RoundedCornerShape(18.dp))
                    .padding(22.dp),
            ) {
                // Header: title + monochrome white ★ pill + original title + metadata + genre chips
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = item.title,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.4).sp,
                            color = OpenTvColors.Content,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (hasScore) {
                            Box(
                                modifier = Modifier
                                    .clip(TvPillShape)
                                    .background(OpenTvColors.fg(0.13f))
                                    .border(1.dp, OpenTvColors.GlassBorder, TvPillShape)
                                    .padding(horizontal = 10.dp, vertical = 3.5.dp),
                            ) {
                                Text(
                                    text = "★ ${item.score}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = OpenTvColors.Content,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (item.originalTitle.isNotBlank() && item.originalTitle != item.title) {
                        Text(
                            text = "Título original: ${item.originalTitle}",
                            fontSize = 12.sp,
                            color = OpenTvColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val metaParts = buildList {
                        add(kindLabel)
                        if (item.year.isNotBlank() && item.year != "—") add(item.year)
                        val dur = formatDurationEs(item.duration)
                        if (dur.isNotBlank()) add(dur)
                        if (seasonsCount > 0) add("$seasonsCount ${if (seasonsCount == 1) "temporada" else "temporadas"}")
                    }
                    val dialogGenres = remember(item.genres) {
                        item.genres.map(::genreEs).filter { it.isNotBlank() }.distinct().take(5)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (metaParts.isNotEmpty()) {
                            Text(
                                text = metaParts.joinToString(" · "),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = OpenTvColors.fg(0.72f),
                                modifier = Modifier.align(Alignment.CenterVertically).padding(end = 4.dp),
                            )
                        }
                        dialogGenres.forEach { g ->
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .clip(TvPillShape)
                                    .background(OpenTvColors.fg(0.09f))
                                    .border(1.dp, OpenTvColors.fg(0.10f), TvPillShape)
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                            ) {
                                Text(g, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = OpenTvColors.fg(0.82f), maxLines = 1)
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(OpenTvColors.fg(0.10f)),
                )

                // Scrollable body: minimalist typography, Dirección & Reparto ABOVE Sinopsis
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .heightIn(max = 310.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (item.director.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "DIRECCIÓN",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.3.sp,
                                color = OpenTvColors.TextMuted,
                            )
                            Text(
                                text = item.director,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = OpenTvColors.Content,
                            )
                        }
                    }

                    if (item.cast.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "REPARTO",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.3.sp,
                                color = OpenTvColors.TextMuted,
                            )
                            Text(
                                text = item.cast.joinToString(", "),
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp,
                                color = OpenTvColors.fg(0.84f),
                            )
                        }
                    }

                    if (item.synopsis.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "SINOPSIS",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.3.sp,
                                color = OpenTvColors.TextMuted,
                            )
                            Text(
                                text = item.synopsis,
                                fontSize = 14.sp,
                                lineHeight = 21.sp,
                                color = OpenTvColors.fg(0.86f),
                            )
                        }
                    }
                }
                TvActionButton(
                    onClick = onClose,
                    label = "Cerrar",
                    modifier = Modifier
                        .align(Alignment.End)
                        .focusRequester(closeFocus),
                )
            }
        }
    }
}

private fun Modifier.tvDetailFocusRing(focused: Boolean, radius: androidx.compose.ui.unit.Dp, color: Color): Modifier = drawWithContent {
    drawContent()
    if (focused) {
        val gap = 3.5.dp.toPx()
        val w = 2.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(-gap + w / 2, -gap + w / 2),
            size = Size(size.width + 2 * gap - w, size.height + 2 * gap - w),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius((radius + 3.5.dp).toPx()),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w),
        )
    }
}

/** v1 TV action button: 37dp pill (or icon-only circle), white 13%; focused = crisp white focus frame. */
@Composable
private fun TvActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: ImageVector? = null,
    contentDescription: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val fg = OpenTvColors.Content
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(37.dp)
            .then(if (label == null) Modifier.width(37.dp) else Modifier)
            .tvDetailFocusRing(focused, 18.5.dp, OpenTvColors.FocusRing)
            .clip(TvPillShape)
            .background(TvPillFill)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .then(if (label != null) Modifier.padding(start = 13.dp, end = 16.dp) else Modifier),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = if (label == null) contentDescription else null,
                tint = fg,
                modifier = Modifier.size(if (label != null) 19.dp else 17.dp),
            )
        }
        if (label != null) {
            if (icon != null) Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

/**
 * [▶ Reproducir / Reanudar] (sources have their own "Fuentes" button next to it). Modern TV focus:
 * fills with the accent and scales 1.05 (graphicsLayer: no layout shift, no ring); unfocused it is
 * a light translucent surface.
 */
@Composable
private fun TvPlayButton(
    label: String,
    progress: Float = 0f,
    onPlay: () -> Unit,
    playModifier: Modifier = Modifier,
) {
    val ui = LocalOpenTvUi.current
    val playInteraction = remember { MutableInteractionSource() }
    val playFocused by playInteraction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)
    val playBg = ui.accent.color
    val playFg = ui.accent.onAccent
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = playModifier
            .tvDetailFocusRing(playFocused, 10.dp, OpenTvColors.FocusRing)
            .height(42.dp)
            .clip(shape)
            .background(playBg)
            .clickable(interactionSource = playInteraction, indication = null, onClick = onPlay)
            .then(
                if (progress > 0f) {
                    Modifier.drawWithContent {
                        drawContent()
                        // Resume progress: 3 dp track along the bottom edge of the play half.
                        val h = 3.dp.toPx()
                        val inset = 14.dp.toPx()
                        val w = size.width - inset * 2
                        val y = size.height - h - 5.dp.toPx()
                        drawRect(playFg.copy(alpha = 0.25f), topLeft = Offset(inset, y), size = Size(w, h))
                        drawRect(playFg, topLeft = Offset(inset, y), size = Size(w * progress.coerceIn(0f, 1f), h))
                    }
                } else Modifier,
            )
            .padding(start = 18.dp, end = 16.dp),
    ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = playFg, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = playFg, maxLines = 1)
    }
}

/**
 * PC glass button (white 6 % fill, 9 % border): label pill when [label] is set, 42 dp circle otherwise.
 * [active] = PC "on" state (white 15 % fill, 30 % border, filled icon). Focus = crisp white focus frame.
 */
@Composable
private fun TvGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    active: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = if (label == null) CircleShape else RoundedCornerShape(10.dp)
    val bg = when {
        active -> OpenTvColors.fg(0.28f)
        OpenTvColors.isLight -> OpenTvColors.fg(0.10f)
        else -> OpenTvColors.fg(0.15f)
    }
    val fg = OpenTvColors.Content
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(42.dp)
            .then(if (label == null) Modifier.width(42.dp) else Modifier)
            .tvDetailFocusRing(focused, if (label == null) 21.dp else 10.dp, OpenTvColors.FocusRing)
            .clip(shape)
            .background(bg)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .then(if (label != null) Modifier.padding(horizontal = 16.dp) else Modifier),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = if (label == null) contentDescription else null,
                tint = fg,
                modifier = Modifier.size(if (label != null) 17.dp else 20.dp),
            )
        }
        if (label != null) {
            if (icon != null) Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
        }
    }
}

/** v1 TV season button: 34dp tall, radius 9, white 13%; focused = white with dark text. */
@Composable
private fun TvSeasonButton(
    text: String,
    selected: Boolean,
    showArrow: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val fg = if (focused) OpenTvColors.OnContent else OpenTvColors.Content
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(34.dp)
            // White focused element grows a little over its neighbours.
            .graphicsLayer {
                val sc = if (focused) 1.06f else 1f
                scaleX = sc
                scaleY = sc
            }
            .clip(TvSeasonShape)
            .background(if (focused) OpenTvColors.Content else TvPillFill)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(start = 15.dp, end = 13.dp),
    ) {
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
        if (showArrow) {
            Spacer(Modifier.width(7.dp))
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = if (focused) OpenTvColors.OnContent else OpenTvColors.fg(0.8f),
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

/**
 * Season selector: the button opens a real dropdown anchored under it (like PC's `<select>`),
 * not a horizontal strip of cards. Focus enters on the current season, D-pad moves, OK picks
 * and Back closes returning the focus to the button.
 */
@Composable
internal fun TvSeasonSelect(
    seasons: List<Int>,
    selectedSeason: Int,
    buttonFocus: FocusRequester,
    onSelect: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    var open by remember { mutableStateOf(false) }
    // 1 = the popup just closed: give the focus back to the season button.
    var restore by remember { mutableIntStateOf(0) }
    // Bottom of the button in window coordinates, to cap the dropdown to the screen.
    var anchorBottomPx by remember { mutableIntStateOf(0) }
    val canOpen = seasons.size > 1

    val screenHeight = configuration.screenHeightDp.dp
    val menuMaxHeight = remember(anchorBottomPx, configuration.screenHeightDp) {
        val anchorBottomDp = with(density) { anchorBottomPx.toDp() }
        // Menu top = button bottom + 8dp gap; keep 16dp of breathing room at the bottom.
        (screenHeight - anchorBottomDp - 24.dp)
            .coerceAtMost(SeasonMenuMaxHeight)
            .coerceAtLeast(96.dp)
    }

    LaunchedEffect(open) {
        if (!open && restore == 1) {
            restore = 0
            buttonFocus.focusSoon()
        }
    }

    Box {
        TvSeasonButton(
            text = "Temporada $selectedSeason",
            selected = false,
            showArrow = canOpen,
            onClick = { if (canOpen) open = true },
            modifier = Modifier
                .focusRequester(buttonFocus)
                .onGloballyPositioned { anchorBottomPx = it.boundsInWindow().bottom.toInt() },
        )
        if (open) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, with(density) { 42.dp.roundToPx() }),
                onDismissRequest = {
                    restore = 1
                    open = false
                },
                properties = PopupProperties(focusable = true),
            ) {
                TvSeasonMenu(
                    seasons = seasons,
                    selectedSeason = selectedSeason,
                    maxHeight = menuMaxHeight,
                    onPick = { season ->
                        restore = 1
                        open = false
                        if (season != selectedSeason) onSelect(season)
                    },
                )
            }
        }
    }
}

/** Five rows at most; longer season lists scroll inside the dropdown. */
private val SeasonMenuRowHeight = 36.dp
private val SeasonMenuMaxHeight = SeasonMenuRowHeight * 5 + 8.dp

/** Waits for the node to be attached (a few frames at most) and focuses it. */
internal suspend fun FocusRequester.focusSoon(frames: Int = 4) {
    repeat(frames) {
        withFrameNanos { }
        val result: Any? = runCatching { requestFocus() }.getOrNull()
        if (result != null && result != false) return
    }
}

/** Dropdown list of seasons: white focused row, accent bar on the current one, internal scrollbar. */
@Composable
private fun TvSeasonMenu(
    seasons: List<Int>,
    selectedSeason: Int,
    maxHeight: Dp,
    onPick: (Int) -> Unit,
) {
    val selectedIdx = remember(seasons, selectedSeason) {
        seasons.indexOf(selectedSeason).coerceAtLeast(0)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIdx - 2).coerceAtLeast(0))
    val selectedFocus = remember { FocusRequester() }
    val shape = RoundedCornerShape(12.dp)
    val accent = LocalOpenTvUi.current.accent.color
    val desiredHeight = SeasonMenuRowHeight * seasons.size + 8.dp
    val menuHeight = desiredHeight.coerceAtMost(maxHeight)
    val showScrollbar = desiredHeight > menuHeight
    LaunchedEffect(Unit) { selectedFocus.focusSoon() }

    Box(
        modifier = Modifier
            .width(200.dp)
            .height(menuHeight)
            .clip(shape)
            .background(if (OpenTvColors.isLight) OpenTvColors.Sheet else Color(0xFF1B1B20))
            .border(1.dp, OpenTvColors.GlassBorderStrong, shape),
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 4.dp, top = 4.dp, end = 9.dp, bottom = 4.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(seasons, key = { _, season -> season }) { idx, season ->
                val selected = idx == selectedIdx
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SeasonMenuRowHeight)
                        .graphicsLayer {
                            val sc = if (focused) 1.03f else 1f
                            scaleX = sc
                            scaleY = sc
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (focused) OpenTvColors.Content else Color.Transparent)
                        .stableFocusRequester(selected, selectedFocus)
                        .clickable(interactionSource = interaction, indication = null) { onPick(season) }
                        .padding(horizontal = 10.dp),
                ) {
                    // Current season: slim accent bar (no check mark).
                    Box(
                        Modifier
                            .width(3.dp)
                            .height(18.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                when {
                                    focused -> OpenTvColors.OnContent
                                    selected -> accent
                                    else -> Color.Transparent
                                },
                            ),
                    )
                    Text(
                        text = "Temporada $season",
                        color = when {
                            focused -> OpenTvColors.OnContent
                            selected -> OpenTvColors.Content
                            else -> OpenTvColors.TextSecondary
                        },
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (showScrollbar) {
            val trackHeight = menuHeight - 12.dp
            val visibleCount = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
            val totalCount = seasons.size.coerceAtLeast(1)
            val thumbHeight = (trackHeight * visibleCount / totalCount).coerceAtLeast(26.dp)
            val maxTravel = (trackHeight - thumbHeight).coerceAtLeast(0.dp)
            val denominator = (totalCount - visibleCount).coerceAtLeast(1)
            val progress = (listState.firstVisibleItemIndex.toFloat() / denominator).coerceIn(0f, 1f)
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 3.dp, top = 6.dp, bottom = 6.dp)
                    .width(3.dp)
                    .height(trackHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(OpenTvColors.fg(0.14f)),
            )
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 3.dp, top = 6.dp)
                    .offset(y = maxTravel * progress)
                    .width(3.dp)
                    .height(thumbHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(OpenTvColors.fg(0.65f)),
            )
        }
    }
}

/** Episode card: PC-like rounded card with a white 2dp frame on focus; long press picks a source. */
@Composable
private fun TvEpisodeCard(
    episode: Episode,
    progress: Float,
    badge: String = "",
    fallbackThumb: String = "",
    onPlay: () -> Unit,
    onPickSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = LocalOpenTvUi.current
    if (ui.liteMode) {
        TvLiteEpisodeCard(episode, progress, onPlay, onPickSource, modifier)
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val cardShape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .width(200.dp)
            .graphicsLayer {
                val sc = if (focused) 1.04f else 1f
                scaleX = sc
                scaleY = sc
            }
            .clip(cardShape)
            .background(OpenTvColors.fg(if (focused) 0.10f else 0.04f))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Color.White else OpenTvColors.fg(0.08f),
                shape = cardShape,
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onLongClick = onPickSource,
                onClick = onPlay,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(OpenTvColors.Ink800),
        ) {
            EpisodeThumb(
                url = episode.thumbnail,
                fallbackUrl = fallbackThumb,
                label = "T${episode.season} · E${episode.number}",
                targetWidthPx = 800,
                modifier = Modifier.fillMaxSize(),
            )
            val epVignette = remember {
                Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0x85000000))
            }
            Box(Modifier.fillMaxSize().background(epVignette))
            if (badge.isNotEmpty()) ResumeBadge(badge, Modifier.align(Alignment.TopStart).padding(6.dp))
            if (progress > 0.02f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color(0x55FFFFFF)), // over artwork
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(ui.accent.color),
                    )
                }
            }
        }
        // PC-like info block inside the card.
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                text = "${episode.number}. ${episode.displayTitle}",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (focused) OpenTvColors.Content else OpenTvColors.fg(0.851f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (episode.runtimeMin > 0) {
                Text(
                    text = "${episode.runtimeMin} min",
                    fontSize = 10.5.sp,
                    color = OpenTvColors.fg(0.55f),
                    maxLines = 1,
                )
            }
        }
    }
}

/** Lite mode episode card: same row and size, designed without a picture (label, title, synopsis). */
@Composable
private fun TvLiteEpisodeCard(
    episode: Episode,
    progress: Float,
    onPlay: () -> Unit,
    onPickSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = modifier
            .width(200.dp)
            .height(150.dp)
            .graphicsLayer {
                val sc = if (focused) 1.04f else 1f
                scaleX = sc
                scaleY = sc
            }
            .clip(TvThumbShape)
            .background(if (focused) OpenTvColors.fg(0.14f) else OpenTvColors.fg(0.051f))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Color.White else OpenTvColors.fg(0.09f),
                shape = TvThumbShape,
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onLongClick = onPickSource,
                onClick = onPlay,
            ),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "EPISODIO ${episode.number}",
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                color = ui.accent.color,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(OpenTvColors.fg(0.071f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Text(
                text = episode.displayTitle,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (focused) OpenTvColors.Content else OpenTvColors.fg(0.902f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (progress > 0.02f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(OpenTvColors.fg(0.2f)),
            ) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(ui.accent.color))
            }
        }
    }
}

/** Related poster: 2:3 art with a white 2dp frame on focus and a subtle focus scale. */
@Composable
private fun TvRelatedPoster(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .width(104.dp)
            .aspectRatio(2f / 3f)
            .graphicsLayer {
                val sc = if (focused) 1.05f else 1f
                scaleX = sc
                scaleY = sc
            }
            .clip(shape)
            .background(OpenTvColors.CardSurface)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Color.White else OpenTvColors.fg(0.08f),
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        OpenTvImage(
            url = item.poster,
            contentDescription = item.title,
            targetWidthPx = 240,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
