package com.visteon.connect.settings

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import com.visteon.connect.bluetooth.NovaRelay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.GhostButton
import com.visteon.connect.core.ui.GoldButton
import com.visteon.connect.core.ui.ScreenScaffold
import com.visteon.connect.core.ui.SectionLabel
import com.visteon.connect.core.ui.VcCard
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.GeocoderProvider
import com.visteon.connect.domain.validation.SettingsField

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onOpenDiagnostics: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }

    Box(Modifier.fillMaxSize()) {
        ScreenScaffold(title = "Settings", subtitle = "Map, routing, guidance and cluster link") {
            val form = state.form
            if (form == null) {
                Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = VcColors.Gold)
                }
                return@ScreenScaffold
            }
            val err = state.errors

            SettingsSection("Starlo online") {
                val link by NovaRelay.enabled.collectAsStateWithLifecycle()
                val linkStatus by NovaRelay.status.collectAsStateWithLifecycle()
                val connected by NovaRelay.connected.collectAsStateWithLifecycle()
                val scope = rememberCoroutineScope()
                val input = remember { mutableStateOf("") }
                val code = remember { mutableStateOf("") }
                val api by NovaRelay.api.collectAsStateWithLifecycle()
                Text(linkStatus, color = VcColors.Gold)
                Text(api, color = VcColors.Gold)
                Text("Use an unbilled project. Test sends a fixed sample to Google. Ask online sends question text. Avoid private details. Keys stay in memory.", color = VcColors.Gold)
                if(!link){
                    SecretField("Gemini API key",input.value){ input.value=it }
                    GhostButton("Test Gemini",onClick={ scope.launch { NovaRelay.test(input.value) } },icon=Icons.Filled.RestartAlt,modifier=Modifier.fillMaxWidth())
                    if(connected){
                        SecretField("Private Pi link code",code.value){ code.value=it }
                        GhostButton("Enable Starlo link",onClick={
                            NovaRelay.request(code.value,input.value)
                            if(NovaRelay.enabled.value){ input.value="";code.value="" }
                        },icon=Icons.Filled.Save,modifier=Modifier.fillMaxWidth())
                    }
                } else GhostButton("Turn off Starlo link",onClick={ NovaRelay.disable() },icon=Icons.Filled.RestartAlt,modifier=Modifier.fillMaxWidth())
            }
            SettingsSection("Map") {
                ConfigField("Style URL", form.map.styleUrl, err[SettingsField.MAP_STYLE_URL], KeyboardType.Uri) { v ->
                    viewModel.edit { it.copy(map = it.map.copy(styleUrl = v)) }
                }
                SecretField("Map API key (optional)", form.map.apiKey) { v ->
                    viewModel.edit { it.copy(map = it.map.copy(apiKey = v)) }
                }
            }
            SettingsSection("Geocoding") {
                Text("Provider type", style = MaterialTheme.typography.titleSmall, color = VcColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GeocoderProvider.entries.forEach { p ->
                        FilterChip(
                            selected = form.geocoder.provider == p,
                            onClick = { viewModel.edit { it.copy(geocoder = it.geocoder.copy(provider = p)) } },
                            label = { Text(if (p == GeocoderProvider.PHOTON) "Photon" else "Nominatim") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VcColors.GoldDim,
                                selectedLabelColor = VcColors.GoldBright,
                            ),
                        )
                    }
                }
                ConfigField("Geocoder base URL", form.geocoder.baseUrl, err[SettingsField.GEOCODER_BASE_URL], KeyboardType.Uri) { v ->
                    viewModel.edit { it.copy(geocoder = it.geocoder.copy(baseUrl = v)) }
                }
                SecretField("Geocoder API key (optional)", form.geocoder.apiKey) { v ->
                    viewModel.edit { it.copy(geocoder = it.geocoder.copy(apiKey = v)) }
                }
            }
            SettingsSection("Routing (Valhalla)") {
                ConfigField("Valhalla base URL", form.routing.valhallaBaseUrl, err[SettingsField.VALHALLA_BASE_URL], KeyboardType.Uri) { v ->
                    viewModel.edit { it.copy(routing = it.routing.copy(valhallaBaseUrl = v)) }
                }
                SecretField("Valhalla API key (optional)", form.routing.apiKey) { v ->
                    viewModel.edit { it.copy(routing = it.routing.copy(apiKey = v)) }
                }
            }
            SettingsSection("Guidance") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Voice guidance", style = MaterialTheme.typography.titleSmall, color = VcColors.TextPrimary)
                        Text("Spoken turn-by-turn instructions", style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary)
                    }
                    Switch(
                        checked = form.guidance.voiceEnabled,
                        onCheckedChange = { v -> viewModel.edit { it.copy(guidance = it.guidance.copy(voiceEnabled = v)) } },
                        colors = SwitchDefaults.colors(checkedThumbColor = VcColors.Black, checkedTrackColor = VcColors.Gold),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text("Distance units", style = MaterialTheme.typography.titleSmall, color = VcColors.TextPrimary)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DistanceUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = form.guidance.units == unit,
                            onClick = { viewModel.edit { it.copy(guidance = it.guidance.copy(units = unit)) } },
                            label = { Text(if (unit == DistanceUnit.METRIC) "Kilometres" else "Miles") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VcColors.GoldDim,
                                selectedLabelColor = VcColors.GoldBright,
                            ),
                        )
                    }
                }
            }
            SettingsSection("Cluster Bluetooth") {
                Text(
                    "Defaults match the Raspberry Pi cluster backend (protocol v1). See BLE_PROTOCOL.md.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VcColors.TextSecondary,
                )
                Spacer(Modifier.height(8.dp))
                ConfigField("Advertised device name", form.ble.deviceName, err[SettingsField.BLE_DEVICE_NAME]) { v ->
                    viewModel.edit { it.copy(ble = it.ble.copy(deviceName = v)) }
                }
                ConfigField("Service UUID", form.ble.serviceUuid, err[SettingsField.BLE_SERVICE_UUID]) { v ->
                    viewModel.edit { it.copy(ble = it.ble.copy(serviceUuid = v)) }
                }
                ConfigField("Position characteristic UUID (type 1)", form.ble.positionUuid, err[SettingsField.BLE_POSITION_UUID]) { v ->
                    viewModel.edit { it.copy(ble = it.ble.copy(positionUuid = v)) }
                }
                ConfigField("Navigation characteristic UUID (type 2)", form.ble.navigationUuid, err[SettingsField.BLE_NAVIGATION_UUID]) { v ->
                    viewModel.edit { it.copy(ble = it.ble.copy(navigationUuid = v)) }
                }
                ConfigField("Route characteristic UUID (type 3)", form.ble.routeUuid, err[SettingsField.BLE_ROUTE_UUID]) { v ->
                    viewModel.edit { it.copy(ble = it.ble.copy(routeUuid = v)) }
                }
                ConfigField("Telemetry characteristic UUID", form.ble.telemetryUuid, err[SettingsField.BLE_TELEMETRY_UUID]) { v ->
                    viewModel.edit { it.copy(ble = it.ble.copy(telemetryUuid = v)) }
                }
                ConfigField("Control characteristic UUID", form.ble.controlUuid, err[SettingsField.BLE_CONTROL_UUID]) { v ->
                    viewModel.edit { it.copy(ble = it.ble.copy(controlUuid = v)) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Stream to cluster", style = MaterialTheme.typography.titleSmall, color = VcColors.TextPrimary)
                        Text("Send position, navigation and route geometry", style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary)
                    }
                    Switch(
                        checked = form.ble.liveUpdates,
                        onCheckedChange = { v -> viewModel.edit { it.copy(ble = it.ble.copy(liveUpdates = v)) } },
                        colors = SwitchDefaults.colors(checkedThumbColor = VcColors.Black, checkedTrackColor = VcColors.Gold),
                    )
                }
                ConfigField(
                    "Position/navigation interval (ms, 500–2000)",
                    form.ble.updateIntervalMs.takeIf { it > 0 }?.toString().orEmpty(),
                    err[SettingsField.BLE_UPDATE_INTERVAL],
                    KeyboardType.Number,
                ) { v ->
                    viewModel.edit { it.copy(ble = it.ble.copy(updateIntervalMs = v.filter(Char::isDigit).take(6).toIntOrNull() ?: 0)) }
                }
            }

            GoldButton("Save settings", onClick = viewModel::save, icon = Icons.Filled.Save, enabled = state.dirty, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            GhostButton("Restore defaults", onClick = viewModel::resetToDefaults, icon = Icons.Filled.RestartAlt, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            GhostButton("Diagnostics", onClick = onOpenDiagnostics, icon = Icons.Filled.MonitorHeart, modifier = Modifier.fillMaxWidth())
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    VcCard(Modifier.fillMaxWidth()) {
        SectionLabel(title)
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = VcColors.Gold,
    unfocusedBorderColor = VcColors.Outline,
    focusedLabelColor = VcColors.Gold,
    cursorColor = VcColors.Gold,
)

@Composable
private fun ConfigField(
    label: String,
    value: String,
    error: String?,
    keyboardType: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, autoCorrectEnabled = false),
        shape = MaterialTheme.shapes.small,
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SecretField(label: String, value: String, onChange: (String) -> Unit) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (visible) "Hide" else "Show")
            }
        },
        shape = MaterialTheme.shapes.small,
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}
