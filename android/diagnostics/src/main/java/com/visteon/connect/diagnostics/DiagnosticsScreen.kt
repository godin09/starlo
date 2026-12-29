package com.visteon.connect.diagnostics

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.visteon.connect.core.format.Formatters
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.InfoRow
import com.visteon.connect.core.ui.LogLine
import com.visteon.connect.core.ui.ScreenScaffold
import com.visteon.connect.core.ui.SectionLabel
import com.visteon.connect.core.ui.VcCard
import com.visteon.connect.core.ui.color
import com.visteon.connect.core.ui.presentation
import com.visteon.connect.domain.model.DistanceUnit
import java.text.DateFormat
import java.util.Date

@Composable
fun DiagnosticsScreen(viewModel: DiagnosticsViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val bleLog by viewModel.bleLog.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val s = state.snapshot

    ScreenScaffold(
        title = "Diagnostics",
        subtitle = "Snapshot " + DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(s.takenAtMs)),
        onBack = onBack,
        actions = {
            IconButton(onClick = viewModel::refresh) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = VcColors.Gold)
            }
        },
    ) {
        Card("Application") {
            InfoRow("Version", state.appVersion)
            InfoRow("Android", "${s.androidRelease} (API ${s.sdkInt})")
            InfoRow("Device", s.device)
        }
        Card("Cluster link") {
            val name = state.settings?.ble?.deviceName ?: "cluster"
            val p = state.connection.presentation(name)
            InfoRow("State", p.title, valueColor = p.tone.color())
            InfoRow("BLE hardware", yesNo(s.bleSupported), valueColor = good(s.bleSupported))
            InfoRow(
                "Bluetooth adapter",
                when (s.bluetoothEnabled) { true -> "On"; false -> "Off"; null -> "Unavailable" },
                valueColor = good(s.bluetoothEnabled == true),
            )
        }
        Card("Location") {
            InfoRow("GPS provider", onOff(s.gpsProviderEnabled), valueColor = good(s.gpsProviderEnabled))
            InfoRow("Network provider", onOff(s.networkProviderEnabled), valueColor = good(s.networkProviderEnabled))
            val units = state.settings?.guidance?.units ?: DistanceUnit.METRIC
            val f = s.lastFix
            if (f == null) {
                InfoRow("Last fix", "None yet", valueColor = VcColors.Warning)
            } else {
                InfoRow("Last fix", Formatters.age(f.ageMs(s.nowElapsedMs)))
                InfoRow("Position", Formatters.coordinate(f.latitude, f.longitude))
                InfoRow("Accuracy", Formatters.accuracy(f.accuracyM, units))
                InfoRow("Provider", f.provider)
                InfoRow("Speed / heading", "${Formatters.speed(f.speedMps, units)} · ${Formatters.cardinal(f.bearingDeg)}")
                f.altitudeM?.let { InfoRow("Altitude", "${it.toInt()} m") }
            }
        }
        Card("Network") {
            InfoRow("Internet", yesNo(s.networkAvailable), valueColor = good(s.networkAvailable))
            InfoRow("Validated", yesNo(s.networkValidated), valueColor = good(s.networkValidated))
        }
        Card("Permissions") {
            s.permissions.forEach { (name, granted) ->
                InfoRow(name, if (granted) "Granted" else "Not granted", valueColor = good(granted))
            }
        }
        state.settings?.let { cfg ->
            Card("Configuration") {
                InfoRow("Map style", cfg.map.styleUrl)
                InfoRow("Geocoder", cfg.geocoder.baseUrl)
                InfoRow("Valhalla", cfg.routing.valhallaBaseUrl)
                InfoRow("API keys set", listOfNotNull(
                    "map".takeIf { cfg.map.apiKey.isNotBlank() },
                    "geocoder".takeIf { cfg.geocoder.apiKey.isNotBlank() },
                    "routing".takeIf { cfg.routing.apiKey.isNotBlank() },
                ).ifEmpty { listOf("none") }.joinToString())
            }
        }
        Card("Bluetooth log") {
            if (bleLog.isEmpty()) {
                Text("No Bluetooth activity yet.", style = MaterialTheme.typography.bodySmall, color = VcColors.TextMuted)
            } else {
                bleLog.takeLast(60).forEach { LogLine(it) }
            }
        }
    }
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) {
    VcCard(Modifier.fillMaxWidth()) {
        SectionLabel(title)
        Spacer(Modifier.height(6.dp))
        content()
    }
    Spacer(Modifier.height(14.dp))
}

private fun yesNo(b: Boolean) = if (b) "Yes" else "No"
private fun onOff(b: Boolean) = if (b) "Enabled" else "Disabled"
private fun good(b: Boolean): Color = if (b) VcColors.Positive else VcColors.Warning
