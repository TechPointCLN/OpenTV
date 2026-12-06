package com.techpoint.opentv.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techpoint.opentv.ui.theme.LocalOpenTvUi

/**
 * TV player HUD matching PC layout: title at the top (no technical quality/peer info),
 * seekbar + playback controls + prominent directional hints at the bottom.
 * Nothing here is focusable: ←/→ seek, OK play/pause, ↓ audio/subtitles, ↑ episodes.
 */
@Composable
fun TvPlayerHud(
    title: String,
    subtitle: String = "",
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    hasEpisodes: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        // Top gradient bar with series/movie title + smaller episode title underneath (same as PC).
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0xDB000000),
                        0.65f to Color(0x66000000),
                        1f to Color.Transparent,
                    ),
                )
                .padding(start = 60.dp, end = 60.dp, top = 32.dp, bottom = 40.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = Color(0xA6FFFFFF),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Bottom gradient bar with seekbar, transport indicators and prominent directional hints.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(220.dp)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.38f to Color(0x66000000),
                        0.72f to Color(0xCC000000),
                        1f to Color(0xF2000000),
                    ),
                ),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 60.dp, end = 60.dp, bottom = 28.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatHudTime(positionMs), color = Color.White, fontSize = 15.sp, style = TabularStyle)
                    Spacer(Modifier.width(14.dp))
                    SeekBar(
                        fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(formatHudTime(durationMs), color = Color(0xB3FFFFFF), fontSize = 15.sp, style = TabularStyle)
                }
                Spacer(Modifier.height(18.dp))
                Box(Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        modifier = Modifier.align(Alignment.Center),
                    ) {
                        HudCircle(size = 44, filled = false) {
                            Icon(Icons.Rounded.Replay10, null, tint = Color.White, modifier = Modifier.size(23.dp))
                        }
                        HudCircle(size = 58, filled = true) {
                            Icon(
                                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                null,
                                tint = Color(0xFF0E0E11),
                                modifier = Modifier.size(31.dp),
                            )
                        }
                        HudCircle(size = 44, filled = false) {
                            Icon(Icons.Rounded.Forward10, null, tint = Color.White, modifier = Modifier.size(23.dp))
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) {
                        if (hasEpisodes) HintPill(icon = Icons.Rounded.KeyboardArrowUp, text = "Episodios")
                        HintPill(icon = Icons.Rounded.KeyboardArrowDown, text = "Audio y subtítulos")
                    }
                }
            }
        }
    }
}

private val TabularStyle = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")

@Composable
private fun SeekBar(fraction: Float, modifier: Modifier = Modifier) {
    val accent = LocalOpenTvUi.current.accent.color
    BoxWithConstraints(modifier = modifier.height(15.dp), contentAlignment = Alignment.CenterStart) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0x3DFFFFFF)),
        ) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(accent))
        }
        Box(
            Modifier
                .offset(x = maxWidth * fraction - 7.5.dp)
                .size(15.dp)
                .clip(CircleShape)
                .background(accent),
        )
    }
}

@Composable
private fun HudCircle(size: Int, filled: Boolean, content: @Composable () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(if (filled) Color.White else Color(0x1FFFFFFF)),
    ) { content() }
}

@Composable
private fun HintPill(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0x1FFFFFFF))
            .padding(start = 13.dp, end = 17.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Text(text, color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private fun formatHudTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

