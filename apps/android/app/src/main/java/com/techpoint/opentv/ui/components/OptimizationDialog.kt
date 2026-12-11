package com.techpoint.opentv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.techpoint.opentv.ui.theme.OpenTvColors

/**
 * First-run optimization (and the owner-triggered reset from Ayuda). The layout never
 * changes when the mode changes; this only selects the performance profile and sources.
 */
@Composable
fun OptimizationDialog(
    lowSpec: Boolean,
    onAccept: () -> Unit,
    onDismiss: (() -> Unit)? = null,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val mode = if (lowSpec) "Ligero" else "Normal"
    Dialog(onDismissRequest = { onDismiss?.invoke() }) {
        Column(
            modifier = Modifier
                .widthIn(max = 620.dp)
                .background(OpenTvColors.BgCanvas, RoundedCornerShape(22.dp))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp))
                .padding(horizontal = 30.dp, vertical = 26.dp),
        ) {
            Text("Optimizando aplicación", color = OpenTvColors.Content, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Vamos a dejar OpenTV lista para este dispositivo.",
                color = OpenTvColors.fg(0.78f),
                fontSize = 16.sp,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Modo recomendado:", color = OpenTvColors.fg(0.7f), fontSize = 15.sp)
                Text(mode, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                if (lowSpec) "Interfaz completa con animaciones y precarga reducidas para mantener la fluidez."
                else "Interfaz completa, mayor calidad de imagen y animaciones.",
                color = OpenTvColors.fg(0.65f),
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(18.dp))
            Text("Fuentes activas", color = OpenTvColors.fg(0.55f), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "Xuper · FuentesTV · Anime TV · Torrentio",
                color = OpenTvColors.Content,
                fontSize = 15.sp,
            )
            Text(
                "Las demás fuentes se quitarán. Tus perfiles, listas e historial no se borran.",
                color = OpenTvColors.fg(0.55f),
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = onAccept,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .focusRequester(focus),
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color(0xFF111111),
                ),
            ) {
                Text("Aplicar y continuar", color = Color(0xFF111111), fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            if (onDismiss != null) {
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text("Ahora no", color = OpenTvColors.fg(0.55f))
                }
            }
        }
    }
}
