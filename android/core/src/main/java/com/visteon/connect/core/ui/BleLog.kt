package com.visteon.connect.core.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.domain.model.BleLogDirection
import com.visteon.connect.domain.model.BleLogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

/** One line of the BLE traffic log (Cluster screen and Diagnostics). */
@Composable
fun LogLine(e: BleLogEntry) {
    val (tag, color) = when (e.direction) {
        BleLogDirection.OUT -> "→" to VcColors.Gold
        BleLogDirection.IN -> "←" to VcColors.Positive
        BleLogDirection.EVENT -> "•" to VcColors.TextSecondary
        BleLogDirection.ERROR -> "!" to VcColors.Negative
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(timeFormat.format(Date(e.timeMs)), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = VcColors.TextMuted)
        Spacer(Modifier.width(8.dp))
        Text(tag, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = color)
        Spacer(Modifier.width(6.dp))
        Text(e.text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = if (e.direction == BleLogDirection.EVENT) VcColors.TextSecondary else VcColors.TextPrimary)
    }
}
