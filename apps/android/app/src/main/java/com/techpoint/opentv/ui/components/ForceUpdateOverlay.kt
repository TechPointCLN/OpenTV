package com.techpoint.opentv.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techpoint.opentv.BuildConfig
import com.techpoint.opentv.R
import com.techpoint.opentv.service.RustServiceBridge
import com.techpoint.opentv.ui.theme.LocalOpenTvUi
import com.techpoint.opentv.ui.theme.OpenTvColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * Full-screen, non-dismissible update screen shown on Android phone, Android TV and Fire TV
 * whenever a newer release exists. Consumes the Back button and auto-focuses the update action
 * on TV remotes so the user can upgrade right inside the app with a single OK press.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ForceUpdateOverlay(
    latestVersion: String,
    releaseNotes: String,
    onRecheck: suspend () -> Unit,
    /** Optional updates (opened from Ajustes) can be closed; the mandatory gate passes null. */
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ui = LocalOpenTvUi.current
    val scope = rememberCoroutineScope()
    val primaryFocus = remember { FocusRequester() }

    var phase by remember { mutableStateOf("available") } // available | downloading | ready | installing | needs-permission | error
    var bytes by remember { mutableLongStateOf(0L) }
    var total by remember { mutableLongStateOf(0L) }
    var progressPct by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf("") }

    // Hard block: Back cannot dismiss the mandatory gate; optional updates close while idle.
    BackHandler(enabled = true) {
        if (onDismiss != null && phase != "downloading" && phase != "installing") onDismiss()
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { primaryFocus.requestFocus() }
    }

    suspend fun triggerInstall() {
        phase = "installing"
        errorMsg = ""
        val inst = RustServiceBridge.callRpc("appUpdate", buildJsonObject { put("action", "install") })
        val st = (inst["state"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        when (st) {
            "needs-permission" -> {
                phase = "needs-permission"
                errorMsg = (inst["errorText"] as? JsonPrimitive)?.contentOrNull
                    ?: "Permite a OpenTV instalar actualizaciones en Configuración y vuelve a pulsar Instalar."
            }
            "installing" -> {
                phase = "ready"
            }
            else -> {
                phase = "error"
                errorMsg = (inst["errorText"] as? JsonPrimitive)?.contentOrNull
                    ?: "No se pudo abrir el instalador del sistema."
            }
        }
    }

    fun startDownloadAndInstall() {
        if (phase == "downloading" || phase == "installing") return
        scope.launch {
            if (phase == "ready" || phase == "needs-permission") {
                triggerInstall()
                return@launch
            }
            phase = "downloading"
            errorMsg = ""
            bytes = 0L
            progressPct = 0

            // Ensure latest metadata is fetched before download
            RustServiceBridge.callRpc("appUpdate", buildJsonObject {
                put("action", "check")
                put("force", true)
            })
            val res = RustServiceBridge.callRpc("appUpdate", buildJsonObject { put("action", "download") })
            val initSt = (res["state"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (initSt == "ready") {
                progressPct = 100
                triggerInstall()
                return@launch
            }
            if (initSt != "downloading") {
                phase = "error"
                errorMsg = (res["errorText"] as? JsonPrimitive)?.contentOrNull
                    ?: "No se pudo iniciar la descarga. Verifica tu conexión."
                return@launch
            }

            while (true) {
                delay(350L)
                val st = RustServiceBridge.callRpc("appUpdate", buildJsonObject { put("action", "status") })
                val s = (st["state"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val b = (st["bytes"] as? JsonPrimitive)?.longOrNull ?: 0L
                val t = (st["total"] as? JsonPrimitive)?.longOrNull ?: 0L
                bytes = b
                total = t
                progressPct = if (t > 0L) ((b * 100L) / t).toInt().coerceIn(0, 100) else 0
                when (s) {
                    "ready" -> {
                        progressPct = 100
                        triggerInstall()
                        return@launch
                    }
                    "error", "idle" -> {
                        phase = "error"
                        errorMsg = (st["error"] as? JsonPrimitive)?.contentOrNull
                            ?.ifBlank { "La descarga se interrumpió. Vuelve a intentarlo." }
                            ?: "La descarga se interrumpió. Vuelve a intentarlo."
                        return@launch
                    }
                }
            }
        }
    }

    @Suppress("UNUSED_VARIABLE")
    val unusedNotes = releaseNotes
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        ui.accent.color.copy(alpha = 0.08f),
                        OpenTvColors.BgCanvas,
                        OpenTvColors.BgCanvas,
                    ),
                ),
            )
            .background(OpenTvColors.BgCanvas.copy(alpha = 0.88f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
            .padding(horizontal = if (ui.isTv) 48.dp else 20.dp, vertical = 24.dp),
    ) {
        val cardShape = RoundedCornerShape(26.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .clip(cardShape)
                .background(if (OpenTvColors.isLight) OpenTvColors.Sheet else Color(0xFF141418))
                .border(1.dp, OpenTvColors.fg(0.14f), cardShape)
                .padding(horizontal = 28.dp, vertical = 30.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(OpenTvColors.fg(0.06f))
                    .border(1.dp, OpenTvColors.GlassBorder, RoundedCornerShape(18.dp)),
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_opentv_logo),
                    contentDescription = "OpenTV",
                    colorFilter = ColorFilter.tint(OpenTvColors.Content),
                    modifier = Modifier.size(30.dp),
                )
            }

            Spacer(Modifier.height(18.dp))

            Text(
                text = "Nueva versión disponible",
                color = OpenTvColors.Content,
                fontSize = if (ui.isTv) 24.sp else 21.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(OpenTvColors.fg(0.06f))
                    .border(1.dp, OpenTvColors.GlassBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME}",
                    color = OpenTvColors.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = OpenTvColors.TextMuted,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "v$latestVersion",
                    color = ui.accent.color,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = if (onDismiss != null) {
                    "Instala la nueva versión para disfrutar de las últimas mejoras."
                } else {
                    "Actualiza OpenTV para continuar con las últimas mejoras."
                },
                color = OpenTvColors.TextSecondary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )

            if (phase == "downloading" || phase == "installing" || phase == "ready") {
                Spacer(Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = when (phase) {
                            "installing" -> "Abriendo instalador…"
                            "ready" -> "Listo para instalar"
                            else -> "Descargando…"
                        },
                        color = OpenTvColors.Content,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (phase == "downloading" && total > 0L) {
                            "${formatMb(bytes)} / ${formatMb(total)} · $progressPct%"
                        } else {
                            "${if (phase == "downloading") progressPct else 100}%"
                        },
                        color = OpenTvColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (if (phase == "downloading") progressPct else 100) / 100f },
                    color = ui.accent.color,
                    trackColor = OpenTvColors.Content.copy(alpha = 0x22 / 255f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                )
            }

            if (errorMsg.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x1FEF4444))
                        .border(0.5.dp, Color(0x4DEF4444), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = errorMsg,
                        color = if (OpenTvColors.isLight) Color(0xFFB42318) else Color(0xFFFFB4B4),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val mainLabel = when (phase) {
                    "downloading" -> "Descargando ($progressPct%)…"
                    "installing" -> "Instalando…"
                    "ready" -> "Instalar ahora"
                    "needs-permission" -> "Ya activé el permiso · Instalar"
                    "error" -> "Reintentar descarga"
                    else -> "Actualizar ahora"
                }
                OpenTvPrimaryButton(
                    text = mainLabel,
                    icon = Icons.Rounded.CloudDownload,
                    onClick = ::startDownloadAndInstall,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(primaryFocus),
                )
                if (phase != "downloading" && phase != "installing") {
                    OpenTvGlassButton(
                        text = "Verificar",
                        icon = Icons.Rounded.Refresh,
                        onClick = { scope.launch { onRecheck() } },
                    )
                }
            }

            if (onDismiss != null && phase != "downloading" && phase != "installing") {
                Spacer(Modifier.height(8.dp))
                OpenTvGlassButton(
                    text = "Ahora no",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun formatMb(bytes: Long): String =
    String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
