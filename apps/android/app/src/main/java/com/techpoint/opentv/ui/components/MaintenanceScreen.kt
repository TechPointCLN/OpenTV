package com.techpoint.opentv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techpoint.opentv.ui.theme.OpenTvColors

/** Temporary production maintenance gate; no app content is reachable behind it. */
@Composable
fun MaintenanceScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OpenTvColors.BgCanvas)
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "OpenTV",
            color = Color.White,
            fontSize = 34.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold,
        )
        Text(
            text = "Estamos en mantenimiento",
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            modifier = Modifier.padding(top = 28.dp),
        )
        Text(
            text = "La aplicación dejó de funcionar temporalmente mientras corregimos varios problemas.\n\nVolverá a estar disponible muy pronto. Gracias por tu paciencia.",
            color = OpenTvColors.fg(0.68f),
            fontSize = 16.sp,
            lineHeight = 24.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
}
