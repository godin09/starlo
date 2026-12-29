package com.visteon.connect.core.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.domain.model.ClusterConnectionState

data class ClusterPresentation(
    val title: String,
    val detail: String,
    val tone: StatusTone,
    val icon: ImageVector,
)

fun ClusterConnectionState.presentation(targetName: String): ClusterPresentation = when (this) {
    ClusterConnectionState.Unsupported -> ClusterPresentation(
        "Not supported", "This device has no Bluetooth Low Energy hardware.", StatusTone.Negative, Icons.Filled.BluetoothDisabled,
    )
    ClusterConnectionState.PermissionRequired -> ClusterPresentation(
        "Permission needed", "Allow Nearby devices access to find $targetName.", StatusTone.Warning, Icons.Filled.Lock,
    )
    ClusterConnectionState.BluetoothOff -> ClusterPresentation(
        "Bluetooth off", "Turn on Bluetooth to connect to $targetName.", StatusTone.Warning, Icons.Filled.BluetoothDisabled,
    )
    ClusterConnectionState.Disconnected -> ClusterPresentation(
        "Not connected", "Bluetooth ready. $targetName is not connected.", StatusTone.Neutral, Icons.Filled.Bluetooth,
    )
    ClusterConnectionState.Scanning -> ClusterPresentation(
        "Scanning", "Looking for $targetName nearby…", StatusTone.Active, Icons.AutoMirrored.Filled.BluetoothSearching,
    )
    is ClusterConnectionState.Connecting -> ClusterPresentation(
        "Connecting", "Connecting to ${deviceName ?: address}…", StatusTone.Active, Icons.AutoMirrored.Filled.BluetoothSearching,
    )
    is ClusterConnectionState.Reconnecting -> ClusterPresentation(
        "Reconnecting",
        if (nextAttemptInMs == null) "Waiting for ${deviceName ?: address} to come back in range…"
        else "Link lost. Retrying ${deviceName ?: address} (attempt $attempt)…",
        StatusTone.Active,
        Icons.AutoMirrored.Filled.BluetoothSearching,
    )
    is ClusterConnectionState.Pairing -> ClusterPresentation(
        "Pairing",
        "Confirm the pairing request on this phone (and on the cluster if shown).",
        StatusTone.Active,
        Icons.Filled.Lock,
    )
    is ClusterConnectionState.Connected -> ClusterPresentation(
        "Connected", "${deviceName ?: "Cluster"} · $address", StatusTone.Positive, Icons.Filled.BluetoothConnected,
    )
    is ClusterConnectionState.Error -> ClusterPresentation(
        "Connection error", message, StatusTone.Negative, Icons.Filled.ErrorOutline,
    )
}

/** Gauge-style ring echoing a cockpit dial; sweeps while a connection is in progress. */
@Composable
fun ClusterRing(presentation: ClusterPresentation, modifier: Modifier = Modifier, size: Dp = 120.dp) {
    val color = presentation.tone.color()
    val busy = presentation.tone == StatusTone.Active
    val transition = rememberInfiniteTransition(label = "ring")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "ringRotation",
    )
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = 6.dp.toPx()
            val inset = stroke / 2
            val arcSize = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(
                color = VcColors.OutlineSoft,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            val sweep = when (presentation.tone) {
                StatusTone.Positive -> 270f
                StatusTone.Active -> 80f
                StatusTone.Neutral -> 0f
                else -> 270f
            }
            if (sweep > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(color.copy(alpha = 0.35f), color, color.copy(alpha = 0.35f))),
                    startAngle = if (busy) rotation else 135f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
            drawCircle(
                brush = Brush.radialGradient(listOf(color.copy(alpha = 0.18f), Color.Transparent)),
                radius = this.size.minDimension / 2.6f,
            )
        }
        Icon(presentation.icon, contentDescription = presentation.title, tint = color, modifier = Modifier.size(size / 3))
    }
}
