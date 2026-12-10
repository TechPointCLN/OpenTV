package com.techpoint.opentv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.window.DialogProperties
import com.techpoint.opentv.ui.theme.LocalOpenTvUi
import com.techpoint.opentv.ui.theme.OpenTvColors

/**
 * One-time post-update notice: a source reset is visible to the user only as an empty
 * list, so explain how to restore it and which sources are the safe default.
 */
@Composable
fun SourcesNoticeDialog(
    onDismiss: () -> Unit,
    onOpenSources: () -> Unit,
) {
    val ui = LocalOpenTvUi.current
    val focusRequester = remember { FocusRequester() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

        Surface(
            color = if (OpenTvColors.isLight) OpenTvColors.Sheet else Color(0xF514161D),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, OpenTvColors.GlassBorderStrong),
            modifier = Modifier
                .fillMaxWidth(if (ui.isTv) 0.54f else 0.9f)
                .widthIn(max = 520.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp)) {
                Text(
                    text = "Revisa tus fuentes",
                    color = OpenTvColors.Content,
                    fontSize = if (ui.isTv) 24.sp else 21.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 29.sp,
                )

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Si desaparecieron al actualizar, vuelve a agregarlas desde Fuentes.",
                    color = OpenTvColors.fg(0.72f),
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Usa primero las recomendadas para tu sistema.",
                    color = OpenTvColors.fg(0.72f),
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp,
                )

                Spacer(Modifier.height(18.dp))
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    OpenTvGlassButton(
                        text = "Entendido",
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                        selected = true,
                    )
                    OpenTvGlassButton(
                        text = "Ver fuentes",
                        onClick = onOpenSources,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
