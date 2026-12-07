package com.techpoint.opentv.ui.components

import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.techpoint.opentv.R
import com.techpoint.opentv.core.model.MediaItem
import com.techpoint.opentv.core.model.StreamSource
import com.techpoint.opentv.core.model.WatchProgress
import com.techpoint.opentv.core.ranking.SourceRanker
import com.techpoint.opentv.service.RustServiceBridge
import com.techpoint.opentv.ui.theme.LocalOpenTvUi
import com.techpoint.opentv.ui.theme.OpenTvColors
import com.techpoint.opentv.ui.theme.V1Icons

@Composable
fun OpenTvImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    targetWidthPx: Int = 340,
    contentScale: ContentScale = ContentScale.Crop,
    // Fill behind the picture; logos with transparency pass Color.Transparent so they keep
    // their tile color (the card surface is white in the light theme).
    background: Color = OpenTvColors.CardSurface,
    /** Called when the picture cannot be loaded (dead URL, offline). */
    onError: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val ui = LocalOpenTvUi.current
    // TV always uses the lean ~60% image width (same memory/decode footprint as lite mode)
    // while keeping hero, detail, and episode artwork visible in normal mode.
    val widthPx = liteWidth(targetWidthPx, ui.liteMode || ui.isTv)
    val resolved = remember(url, widthPx) {
        if (url.isNullOrBlank()) null
        else RustServiceBridge.resizedImageUrl(url, widthPx) ?: url
    }
    if (resolved == null) {
        Box(modifier = modifier.background(background))
        return
    }
    AsyncImage(
        model = remember(resolved, widthPx) {
            ImageRequest.Builder(ctx)
                .data(resolved)
                .size(widthPx)
                .build()
        },
        contentDescription = contentDescription,
        contentScale = contentScale,
        modifier = modifier.background(background),
        onError = onError?.let { cb -> { _ -> cb() } },
    )
}

/**
 * Episode still that falls back to the series backdrop ([fallbackUrl]) when the episode has
 * no picture or fails to load, and only shows the generic OpenTV artwork (logo + "E3")
 * when both are unavailable. Fills its parent box.
 */
@Composable
fun EpisodeThumb(
    url: String?,
    label: String,
    modifier: Modifier = Modifier,
    targetWidthPx: Int = 320,
    fallbackUrl: String? = null,
) {
    var primaryFailed by remember(url) { mutableStateOf(false) }
    var fallbackFailed by remember(fallbackUrl) { mutableStateOf(false) }
    val primaryOk = !url.isNullOrBlank() && !primaryFailed
    val fallbackOk = !fallbackUrl.isNullOrBlank() && fallbackUrl != url && !fallbackFailed
    val activeUrl = when {
        primaryOk -> url
        fallbackOk -> fallbackUrl
        else -> null
    }
    if (!activeUrl.isNullOrBlank()) {
        Box(modifier = modifier) {
            OpenTvImage(
                url = activeUrl,
                contentDescription = null,
                targetWidthPx = targetWidthPx,
                modifier = Modifier.fillMaxSize(),
            )
            // Subtle cinematic filter: softens loud colors and adds depth.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.10f)),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0f to Color.Black.copy(alpha = 0.18f),
                                0.35f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.42f),
                            ),
                        ),
                    ),
            )
        }
        return
    }
    Column(
        modifier = modifier.background(
            Brush.verticalGradient(
                listOf(OpenTvColors.Ink800, OpenTvColors.Ink900),
            ),
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_opentv_logo),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(OpenTvColors.Content),
            contentDescription = null,
            modifier = Modifier.size(24.dp).alpha(0.22f),
        )
        if (label.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = label.uppercase(),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                color = OpenTvColors.TextMuted,
                maxLines = 1,
            )
        }
    }
}

/**
 * Exact OpenTV v1 Poster Card (`inicio.jpg`, `peliculas.jpg`, `ficha.jpg`, `buscador.jpg`):
 * Clean full-art `2:3` poster with `16.dp` radius and no cluttered overlay badges.
 * When a poster is missing, renders the exact v1 dark tile with centered OpenTV TV mark + title.
 */
@Composable
fun PosterCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 144.dp,
    showCaptionBelow: Boolean = false,
    showMetaBelow: Boolean = false,
    // Long press (OK held on TV) = remove; a trash badge shows on the focused card.
    onLongClick: (() -> Unit)? = null,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    val focusScale = if (focused && ui.isTv) 1.07f else 1f
    val borderColor = if (focused) ui.accent.color else OpenTvColors.GlassBorder
    val borderWidth = if (focused) 3.dp else 1.dp

    Column(
        modifier = modifier
            .width(width)
            .zIndex(if (focused) 10f else 0f)
            .graphicsLayer {
                scaleX = focusScale
                scaleY = focusScale
            }
            // The remote's menu key (☰) does the same as a long press.
            .then(
                if (onLongClick != null) {
                    Modifier.onPreviewKeyEvent { ev ->
                        if (ev.key == Key.Menu && ev.type == KeyEventType.KeyUp) {
                            onLongClick()
                            true
                        } else ev.key == Key.Menu
                    }
                } else Modifier,
            )
            .rememberFocus()
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(shape)
                .border(borderWidth, borderColor, shape)
                .background(OpenTvColors.CardSurface),
        ) {
            val imgUrl = item.poster.ifBlank { item.backdrop }
            if (imgUrl.isNotBlank()) {
                OpenTvImage(
                    url = imgUrl,
                    contentDescription = item.title,
                    targetWidthPx = if (ui.isTv) 300 else 360,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // Exact v1 fallback poster tile (`buscador.jpg`)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    modifier = Modifier.fillMaxSize().padding(14.dp),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_opentv_logo),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(OpenTvColors.Content),
                        contentDescription = null,
                        modifier = Modifier.size(34.dp).alpha(0.32f),
                    )
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = OpenTvColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onLongClick != null && focused) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color(0xBF000000)),
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Quitar", tint = Color.White, modifier = Modifier.size(13.dp))
                }
            }
        }

        if (showCaptionBelow) {
            Spacer(Modifier.height(7.dp))
            Text(
                text = item.title,
                color = if (focused) OpenTvColors.Content else OpenTvColors.TextSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showMetaBelow) {
                val typeLbl = when {
                    item.isAnime -> "Anime"
                    item.isSeries -> "Serie"
                    else -> "Película"
                }
                val sub = listOf(item.year.takeIf { it.isNotBlank() && it != "—" }, typeLbl)
                    .filterNotNull()
                    .joinToString(" · ")
                Text(
                    text = sub,
                    color = OpenTvColors.TextMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun ContinueWatchingCard(
    entry: WatchProgress,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 248.dp,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    val scale = if (focused && ui.isTv) 1.05f else 1f

    Column(
        modifier = modifier
            .width(width)
            .zIndex(if (focused) 10f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(shape)
                .border(
                    width = if (focused) 3.dp else 1.dp,
                    color = if (focused) ui.accent.color else OpenTvColors.GlassBorder,
                    shape = shape,
                )
                .background(OpenTvColors.CardSurface),
        ) {
            OpenTvImage(
                url = entry.backdrop.ifBlank { entry.poster },
                contentDescription = entry.title,
                targetWidthPx = 460,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.35f to Color.Transparent,
                            1.0f to Color(0xDE0E0E11),
                        ),
                    ),
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (focused) ui.accent.color else Color(0xA60E0E11))
                    .border(1.5.dp, Color(0x99FFFFFF), CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Continuar",
                    tint = if (focused) ui.accent.onAccent else Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.season > 0 && entry.episode > 0) {
                    Text(
                        text = (if (entry.upNext) "Siguiente · " else "") + "T${entry.season} · E${entry.episode}" +
                            if (entry.episodeTitle.isNotBlank()) " · ${entry.episodeTitle}" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xB8FFFFFF),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(Color(0x4DFFFFFF)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(entry.progress.coerceIn(0.03f, 1f))
                        .fillMaxHeight()
                        .background(ui.accent.color),
                )
            }
        }
    }
}

/**
 * Exact replica of OpenTV v1 Hero Banner (`docs/screenshots/inicio.jpg`):
 * - Short kicker (`SERIE` / `PELÍCULA` / `ANIME`)
 * - Bold display title
 * - Line 1 meta: `★ 6.8 · 2022 · Serie`
 * - Line 2 muted genres: `Acción · Aventura · Drama`
 * - 2-line synopsis
 * - `[▶ Reproducir]`, `[ⓘ Más información]`, round `[🔖]` Mi lista + bottom-right pill dots.
 */
@Composable
fun HeroBanner(
    items: List<MediaItem>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    isInMyList: (String) -> Boolean,
    onPlay: (MediaItem) -> Unit,
    onDetails: (MediaItem) -> Unit,
    onToggleList: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val item = items.getOrNull(selectedIndex) ?: items.firstOrNull() ?: return
    val ui = LocalOpenTvUi.current
    val inList = isInMyList(item.id)
    val heroHeight = if (ui.isTv) 388.dp else 435.dp
    val heroBg = OpenTvColors.BgCanvas

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heroHeight)
            .background(OpenTvColors.BgCanvas),
    ) {
        OpenTvImage(
            // Lite mode: the hero keeps its text and buttons, without the big artwork.
            url = if (ui.liteMode) null else item.backdrop.ifBlank { item.poster },
            contentDescription = item.title,
            targetWidthPx = if (ui.isTv) 1280 else 1080,
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(if (ui.isTv) 0.84f else 1f)
                .align(Alignment.TopEnd),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to heroBg,
                        0.28f to heroBg.copy(alpha = 0xD9 / 255f),
                        0.58f to heroBg.copy(alpha = 0x38 / 255f),
                        0.82f to Color.Transparent,
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to heroBg.copy(alpha = 0x88 / 255f),
                        0.20f to Color.Transparent,
                        0.66f to heroBg.copy(alpha = 0xAA / 255f),
                        1.0f to heroBg,
                    ),
                ),
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(if (ui.isTv) 0.62f else 0.94f)
                .padding(
                    start = if (ui.isTv) 28.dp else 18.dp,
                    end = 18.dp,
                    bottom = 24.dp,
                ),
        ) {
            val titleSize = when {
                item.title.length > 34 -> 26.sp
                item.title.length > 22 -> 32.sp
                else -> if (ui.isTv) 38.sp else 33.sp
            }
            Text(
                text = item.title,
                fontSize = titleSize,
                lineHeight = titleSize * 1.06f,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.6).sp,
                color = OpenTvColors.Content,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // Line 1 meta: ★ 6.8 · 2022 · 2 h 5 min · Película
            val metaLine = buildList {
                if (item.score.isNotBlank() && item.score != "—") add("★ ${item.score}")
                if (item.year.isNotBlank() && item.year != "—") add(item.year)
                val dur = formatDurationEs(item.duration)
                if (dur.isNotBlank()) add(dur)
                add(if (item.isAnime) "Anime" else if (item.isSeries) "Serie" else "Película")
            }.joinToString(" · ")
            Text(
                text = metaLine,
                color = OpenTvColors.fg(0xE8 / 255f),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )

            // Line 2 genres: Acción • Aventura • Drama
            val heroGenres = formatHeroGenres(item.genres, max = 3)
            if (heroGenres.isNotBlank()) {
                Text(
                    text = heroGenres,
                    color = OpenTvColors.TextMuted,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (item.synopsis.isNotBlank()) {
                Text(
                    text = item.synopsis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = OpenTvColors.fg(0xD4 / 255f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(6.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OpenTvPrimaryButton(
                    text = "Reproducir",
                    icon = Icons.Rounded.PlayArrow,
                    onClick = { onPlay(item) },
                )
                OpenTvGlassButton(
                    text = "Más información",
                    icon = Icons.Rounded.Info,
                    onClick = { onDetails(item) },
                )
                OpenTvRoundIconButton(
                    icon = if (inList) Icons.Rounded.Bookmark else V1Icons.MyListAdd,
                    contentDescription = if (inList) "En Mi lista" else "Agregar a Mi lista",
                    selected = inList,
                    onClick = { onToggleList(item) },
                )
            }
        }

        if (items.size > 1) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 22.dp, bottom = 28.dp),
            ) {
                items.take(6).forEachIndexed { idx, _ ->
                    val active = idx == selectedIndex
                    Box(
                        modifier = Modifier
                            .width(if (active) 28.dp else 12.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (active) ui.accent.color else OpenTvColors.Content.copy(alpha = 0.3f))
                            .clickable { onSelectIndex(idx) },
                    )
                }
            }
        }
    }
}

@Composable
fun OpenTvPrimaryButton(
    text: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    val focusColor = OpenTvColors.FocusRing

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(44.dp)
            .drawWithContent {
                drawContent()
                if (focused && ui.isTv) {
                    val gap = 3.5.dp.toPx()
                    val w = 2.dp.toPx()
                    drawRoundRect(
                        color = focusColor,
                        topLeft = Offset(-gap + w / 2, -gap + w / 2),
                        size = Size(size.width + 2 * gap - w, size.height + 2 * gap - w),
                        cornerRadius = CornerRadius(15.5.dp.toPx()),
                        style = Stroke(width = w),
                    )
                }
            }
            .clip(shape)
            .background(ui.accent.color)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = ui.accent.onAccent,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            color = ui.accent.onAccent,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            maxLines = 1,
        )
    }
}

@Composable
fun OpenTvGlassButton(
    text: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        focused -> OpenTvColors.fg(0.22f)
        selected -> OpenTvColors.fg(0.24f)
        else -> if (OpenTvColors.isLight) OpenTvColors.fg(0.10f) else OpenTvColors.fg(0.15f)
    }
    val fg = OpenTvColors.Content

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(bg)
            .then(if (focused && ui.isTv) Modifier.border(2.dp, OpenTvColors.FocusRing, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp),
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(text = text, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1)
    }
}

@Composable
fun OpenTvRoundIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    tintOverride: Color? = null,
    useAccentFill: Boolean = false,
    size: Dp = 44.dp,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val bg = when {
        useAccentFill -> ui.accent.color
        focused -> OpenTvColors.fg(0.24f)
        selected -> OpenTvColors.fg(0.28f)
        else -> if (OpenTvColors.isLight) OpenTvColors.fg(0.10f) else OpenTvColors.fg(0.15f)
    }
    val fg = when {
        useAccentFill -> ui.accent.onAccent
        tintOverride != null -> tintOverride
        else -> OpenTvColors.Content
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .then(if (focused && ui.isTv) Modifier.border(2.dp, OpenTvColors.FocusRing, CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription, tint = fg, modifier = Modifier.size(19.dp))
    }
}

@Composable
fun OpenTvChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(999.dp)
    val bg by animateColorAsState(
        when {
            selected -> ui.accent.color
            focused -> OpenTvColors.GlassFillFocus
            else -> OpenTvColors.GlassFill
        },
        label = "chipBg",
    )
    val fg = if (selected) ui.accent.onAccent else OpenTvColors.Content

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .alpha(if (dimmed && !selected && !focused) 0.42f else 1f)
            .height(34.dp)
            .clip(shape)
            .background(bg)
            .border(
                width = if (focused) 2.5.dp else 1.dp,
                color = if (focused) ui.accent.color else if (selected) Color.Transparent else OpenTvColors.GlassBorder,
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 13.dp),
    ) {
        Text(
            text = label,
            color = fg,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 12.5.sp,
            maxLines = 1,
        )
    }
}

/**
 * "Elegir fuente": simple list for everyone, same design as the PC `SourcePickerModal`.
 * - Three dropdown filters (`Calidad`, `Idioma`, `Tipo`) that only list values present.
 * - The ranker's best pick on top, marked `Recomendada` (mint `#7EE2A8`).
 * - One plain row per source: quality badge, language in Spanish, Directo/Torrent, size, plugin.
 * On TV focus starts on the recommended row; each dropdown opens a small D-pad list
 * (focus on the current value, Back closes it and focus returns to the button). No blur.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourcePickerDialog(
    title: String,
    sources: List<StreamSource>,
    loading: Boolean,
    isEpisode: Boolean = false,
    providers: List<Pair<String, String>> = emptyList(),
    hasMoreWaves: Boolean = false,
    onSearchDirective: ((mode: String, providerId: String?) -> Unit)? = null,
    onSelect: (StreamSource) -> Unit,
    onDismiss: () -> Unit,
) {
    val ui = LocalOpenTvUi.current
    var filters by remember { mutableStateOf(SourceRanker.SourcePickerFilters()) }

    val langOptions = remember {
        listOf(
            SourceRanker.PickerOption("all", "Todos", -1),
            SourceRanker.PickerOption("latino", "Latino", -1),
            SourceRanker.PickerOption("castellano", "Castellano", -1),
            SourceRanker.PickerOption("original", "Inglés / Original", -1),
            SourceRanker.PickerOption("multi", "Multi-audio", -1),
        )
    }
    val typeOptions = remember {
        listOf(
            SourceRanker.PickerOption("all", "Todas", -1),
            SourceRanker.PickerOption("direct", "Directas", -1),
            SourceRanker.PickerOption("torrent", "Torrents", -1),
        )
    }
    val qualityOptions = remember {
        listOf(
            SourceRanker.PickerOption("all", "Todas", -1),
            SourceRanker.PickerOption("4K", "4K", -1),
            SourceRanker.PickerOption("1080p", "1080p", -1),
            SourceRanker.PickerOption("light", "720p / Ligero", -1),
        )
    }
    val sortOptions = remember {
        listOf(
            SourceRanker.PickerOption("recommended", "Recomendadas", -1),
            SourceRanker.PickerOption("fastest", "Más rápidas", -1),
            SourceRanker.PickerOption("quality", "Mejor calidad", -1),
            SourceRanker.PickerOption("lightest", "Menor peso", -1),
        )
    }
    val providerOptions = remember(providers, sources) {
        val map = LinkedHashMap<String, String>()
        for ((id, name) in providers) {
            if (id.isNotBlank() && name.isNotBlank()) map[id] = name
        }
        for (s in sources) {
            val id = s.addonId.ifBlank { s.addonName }
            if (id.isNotBlank() && id !in map) map[id] = s.addonName.ifBlank { id }
        }
        buildList {
            add(SourceRanker.PickerOption("", "Todos", -1))
            map.forEach { (id, name) -> add(SourceRanker.PickerOption(id, name, -1)) }
        }
    }

    val filtered = remember(sources, filters, isEpisode) {
        SourceRanker.applySourcePickerFilters(sources, filters, isEpisode)
            // Rows are keyed by id: two installs of the same plugin can yield the same id.
            .distinctBy { it.id }
    }
    val recommended = filtered.firstOrNull()
    val others = if (filtered.size > 1) filtered.drop(1) else emptyList()

    // TV: land on the recommended source once, so OK plays the best pick right away.
    val recFocus = remember { FocusRequester() }
    var initialFocusDone by remember { mutableStateOf(false) }
    LaunchedEffect(recommended != null) {
        if (ui.isTv && recommended != null && !initialFocusDone) {
            initialFocusDone = true
            withFrameNanos { }
            runCatching { recFocus.requestFocus() }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = if (OpenTvColors.isLight) OpenTvColors.Sheet else Color(0xF5111114),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, OpenTvColors.GlassBorderStrong),
            modifier = Modifier
                .fillMaxWidth(if (ui.isTv) 0.80f else 0.95f)
                .fillMaxHeight(0.88f),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header + interactive smart filters
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Buscar fuentes", style = MaterialTheme.typography.headlineMedium)
                            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OpenTvRoundIconButton(Icons.Rounded.Close, "Cerrar", onDismiss, size = 36.dp)
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        PickerSelect(
                            label = "Idioma",
                            value = filters.lang,
                            options = langOptions,
                            isActive = filters.lang != "all",
                            onChange = { filters = filters.copy(lang = it) },
                            compact = ui.isTv,
                        )
                        PickerSelect(
                            label = "Tipo",
                            value = filters.type,
                            options = typeOptions,
                            isActive = filters.type != "all",
                            onChange = { next ->
                                filters = filters.copy(type = next)
                                val mode = when (next) {
                                    "torrent" -> "torrents"
                                    "direct" -> "direct"
                                    else -> "full"
                                }
                                onSearchDirective?.invoke(mode, null)
                            },
                            compact = ui.isTv,
                        )
                        PickerSelect(
                            label = "Calidad",
                            value = filters.quality,
                            options = qualityOptions,
                            isActive = filters.quality != "all",
                            onChange = { filters = filters.copy(quality = it) },
                            compact = ui.isTv,
                        )
                        PickerSelect(
                            label = "Ordenar",
                            value = filters.sort,
                            options = sortOptions,
                            isActive = filters.sort != "recommended",
                            onChange = { filters = filters.copy(sort = it) },
                            compact = ui.isTv,
                        )
                        if (providerOptions.size > 2) {
                            PickerSelect(
                                label = "Proveedor",
                                value = filters.provider,
                                options = providerOptions,
                                isActive = filters.provider.isNotEmpty(),
                                onChange = { next ->
                                    filters = filters.copy(provider = next)
                                    if (next.isNotBlank()) onSearchDirective?.invoke("provider", next)
                                },
                                compact = ui.isTv,
                            )
                        }
                    }
                    if (filters.isActive) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            OpenTvGlassButton(
                                text = "Quitar filtros",
                                onClick = { filters = SourceRanker.SourcePickerFilters() },
                            )
                        }
                    }
                }

                HorizontalDivider(color = OpenTvColors.SubtleDivider)

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        loading && sources.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Buscando en tus fuentes…", style = MaterialTheme.typography.bodyLarge)
                        }
                        filtered.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                if (sources.isEmpty()) "No se encontraron fuentes." else "No hay fuentes con esos filtros.",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                        else -> LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            if (recommended != null) {
                                item(key = "rec_${recommended.id}") {
                                    PickerSourceRow(
                                        source = recommended,
                                        isRecommended = true,
                                        onClick = { onSelect(recommended) },
                                        modifier = Modifier.focusRequester(recFocus),
                                    )
                                }
                            }
                            if (others.isNotEmpty()) {
                                item(key = "hdr_more") {
                                    Row(
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
                                    ) {
                                        Text("Más opciones", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            "${others.size} ${if (others.size == 1) "fuente" else "fuentes"}",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                }
                                items(others, key = { it.id }) { src ->
                                    PickerSourceRow(source = src, isRecommended = false, onClick = { onSelect(src) })
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = OpenTvColors.SubtleDivider)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    val count = "${filtered.size} ${if (filtered.size == 1) "fuente" else "fuentes"}"
                    Text(
                        if (loading) "$count · buscando más…" else count,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (hasMoreWaves && !loading && onSearchDirective != null) {
                            OpenTvGlassButton(
                                text = "Buscar más fuentes",
                                onClick = { onSearchDirective("full", null) },
                            )
                        }
                        OpenTvGlassButton(text = "Cancelar", onClick = onDismiss)
                    }
                }
            }
        }
    }
}

/** Filter dropdown: a focusable button that opens a small list anchored below it. */
@Composable
fun PickerSelect(
    label: String,
    value: String,
    options: List<SourceRanker.PickerOption>,
    onChange: (String) -> Unit,
    compact: Boolean = false,
    isActive: Boolean = value != "all" && value.isNotEmpty(),
) {
    val ui = LocalOpenTvUi.current
    var open by remember { mutableStateOf(false) }
    var wasOpen by remember { mutableStateOf(false) }
    val buttonFocus = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val current = options.firstOrNull { it.value == value } ?: options.firstOrNull()
    val shape = RoundedCornerShape(12.dp)
    val density = LocalDensity.current

    // Focus goes back to the button once the list closes (pick or Back).
    LaunchedEffect(open) {
        if (open) {
            wasOpen = true
        } else if (wasOpen) {
            withFrameNanos { }
            runCatching { buttonFocus.requestFocus() }
        }
    }

    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
            modifier = Modifier
                .height(if (compact) 38.dp else 42.dp)
                .clip(shape)
                .background(
                    when {
                        focused || open -> OpenTvColors.GlassFillFocus
                        isActive -> OpenTvColors.fg(0.14f)
                        else -> OpenTvColors.GlassFill
                    },
                )
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = when {
                        focused -> OpenTvColors.FocusRing
                        open || isActive -> ui.accent.color
                        else -> OpenTvColors.GlassBorder
                    },
                    shape = shape,
                )
                .focusRequester(buttonFocus)
                .clickable(interactionSource = interaction, indication = null) { open = true }
                .padding(horizontal = if (compact) 12.dp else 14.dp),
        ) {
            Text(
                text = label,
                color = OpenTvColors.TextMuted,
                fontSize = if (compact) 11.5.sp else 12.5.sp,
                maxLines = 1,
            )
            Text(
                text = current?.label.orEmpty(),
                color = OpenTvColors.Content,
                fontWeight = FontWeight.SemiBold,
                fontSize = if (compact) 12.5.sp else 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = OpenTvColors.TextSecondary,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp),
            )
        }
        if (open) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, with(density) { (if (compact) 40.dp else 50.dp).roundToPx() }),
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                PickerOptionList(
                    options = options,
                    value = value,
                    compact = compact,
                    onPick = {
                        onChange(it)
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
private fun PickerOptionList(
    options: List<SourceRanker.PickerOption>,
    value: String,
    compact: Boolean = false,
    onPick: (String) -> Unit,
) {
    val ui = LocalOpenTvUi.current
    val selectedFocus = remember { FocusRequester() }
    val shape = RoundedCornerShape(if (compact) 10.dp else 12.dp)
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { selectedFocus.requestFocus() }
    }
    Column(
        modifier = Modifier
            .widthIn(min = if (compact) 148.dp else 200.dp, max = if (compact) 210.dp else 320.dp)
            .heightIn(max = if (compact) 220.dp else 300.dp)
            .clip(shape)
            .background(if (OpenTvColors.isLight) OpenTvColors.Sheet else Color(0xFF1B1B20))
            .border(1.dp, OpenTvColors.GlassBorderStrong, shape)
            .verticalScroll(rememberScrollState())
            .padding(4.dp),
    ) {
        options.forEach { o ->
            val selected = o.value == value
            val interaction = remember(o.value) { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            val itemShape = RoundedCornerShape(if (compact) 8.dp else 9.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 36.dp else 44.dp)
                    .clip(itemShape)
                    .background(if (focused) OpenTvColors.GlassFillFocus else Color.Transparent)
                    .then(if (focused) Modifier.border(2.dp, ui.accent.color, itemShape) else Modifier)
                    .then(if (selected) Modifier.focusRequester(selectedFocus) else Modifier)
                    .clickable(interactionSource = interaction, indication = null) { onPick(o.value) }
                    .padding(horizontal = if (compact) 10.dp else 12.dp),
            ) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    tint = if (selected) ui.accent.color else Color.Transparent,
                    modifier = Modifier.size(if (compact) 15.dp else 18.dp),
                )
                Text(
                    o.label,
                    color = if (selected) OpenTvColors.Content else OpenTvColors.TextSecondary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = if (compact) 12.5.sp else 14.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (o.count >= 0) {
                    Text("${o.count}", color = OpenTvColors.TextSubtle, fontSize = if (compact) 11.sp else 12.5.sp)
                }
            }
        }
    }
}

@Composable
private fun PickerSourceRow(
    source: StreamSource,
    isRecommended: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    val hasQuality = source.quality != "unknown"
    // The plugin's own text is the row: file / release name big, the rest as sent (same as PC).
    val text = remember(source.id) { SourceRanker.sourceDisplayText(source) }

    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                when {
                    focused -> OpenTvColors.Content.copy(alpha = 0x20 / 255f)
                    isRecommended -> Color(0x0F7EE2A8)
                    else -> Color.Transparent
                },
            )
            .then(
                when {
                    focused -> Modifier.border(2.dp, ui.accent.color, shape)
                    isRecommended -> Modifier.border(1.dp, Color(0x4D7EE2A8), shape)
                    else -> Modifier
                },
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .padding(top = 2.dp)
                .width(70.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (hasQuality) OpenTvColors.Content else OpenTvColors.Content.copy(alpha = 0x1A / 255f)),
        ) {
            Text(
                text = SourceRanker.qualityLabel(source),
                color = if (hasQuality) OpenTvColors.OnContent else OpenTvColors.TextSecondary,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.5.sp,
            )
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (isRecommended) {
                Text(
                    text = "Recomendada",
                    color = Color(0xFF0E0E11),
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(bottom = 2.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(OpenTvColors.MintGreen)
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                )
            }
            Text(
                text = text.main,
                color = OpenTvColors.Content,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 19.sp,
            )
            text.details.forEach { line ->
                Text(
                    text = line,
                    color = OpenTvColors.TextMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

/** Lite mode asks for ~60 % of the usual width: sharp enough, far fewer bytes and less RAM. */
internal fun liteWidth(widthPx: Int, lite: Boolean): Int =
    if (lite) (widthPx * 0.6f).toInt().coerceAtLeast(160) else widthPx
