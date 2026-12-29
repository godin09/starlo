package com.visteon.connect.bluetooth.ui

import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SignalCellularAlt1Bar
import androidx.compose.material.icons.filled.SignalCellularAlt2Bar
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.visteon.connect.core.permissions.AppPermissions
import com.visteon.connect.core.permissions.rememberPermissionState
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.ClusterRing
import com.visteon.connect.core.ui.GhostButton
import com.visteon.connect.core.ui.GoldButton
import com.visteon.connect.core.ui.InfoRow
import com.visteon.connect.core.ui.LogLine
import com.visteon.connect.core.ui.ScreenScaffold
import com.visteon.connect.core.ui.SectionLabel
import com.visteon.connect.core.ui.StatusPill
import com.visteon.connect.core.ui.VcCard
import com.visteon.connect.core.ui.presentation
import com.visteon.connect.domain.model.ClusterConnectionState
import com.visteon.connect.domain.model.ClusterDevice

@Composable
fun BluetoothScreen(
    viewModel: BluetoothViewModel,
    onOpenSettings: () -> Unit,
) {
    val board by viewModel.board.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val log by viewModel.log.collectAsStateWithLifecycle()
    val ready by viewModel.linkReady.collectAsStateWithLifecycle()
    val stats by viewModel.stats.collectAsStateWithLifecycle()
    val bridge by viewModel.bridge.collectAsStateWithLifecycle()
    val permission = rememberPermissionState(AppPermissions.bluetooth, AppPermissions::hasBluetooth) {
        viewModel.refresh()
    }
    val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.refresh()
    }
    val snackbar = remember { SnackbarHostState() }
    // Ticks once per second so "x s ago" stays current.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            kotlinx.coroutines.delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    val c = state.connection
    val p = c.presentation(state.ble.deviceName)

    Box(Modifier.fillMaxSize()) {
        ScreenScaffold(title = "Cluster", subtitle = "Bluetooth LE link to ${state.ble.deviceName}") {
            if(c is ClusterConnectionState.Connected) {
                VehiclePanel(board,viewModel::change)
            }
            VcCard(Modifier.fillMaxWidth(), highlighted = c is ClusterConnectionState.Connected) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    ClusterRing(p, size = 132.dp)
                    Spacer(Modifier.height(16.dp))
                    StatusPill(p.title, p.tone)
                    Spacer(Modifier.height(10.dp))
                    Text(p.detail, style = MaterialTheme.typography.bodyMedium, color = VcColors.TextSecondary, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(20.dp))
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (c) {
                            ClusterConnectionState.Unsupported -> Unit
                            ClusterConnectionState.PermissionRequired ->
                                GoldButton("Allow nearby devices", onClick = permission::request, icon = Icons.Filled.Lock, modifier = Modifier.fillMaxWidth())
                            ClusterConnectionState.BluetoothOff -> GoldButton(
                                "Turn on Bluetooth",
                                onClick = {
                                    try {
                                        enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                                    } catch (_: SecurityException) {
                                        viewModel.refresh()
                                    } catch (_: ActivityNotFoundException) {
                                        viewModel.refresh()
                                    }
                                },
                                icon = Icons.Filled.PowerSettingsNew,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            ClusterConnectionState.Scanning -> {
                                LinearProgressIndicator(Modifier.fillMaxWidth(), color = VcColors.Gold, trackColor = VcColors.OutlineSoft)
                                GhostButton("Stop scanning", onClick = viewModel::stopScan, icon = Icons.Filled.Close, modifier = Modifier.fillMaxWidth())
                            }
                            is ClusterConnectionState.Connecting, is ClusterConnectionState.Reconnecting, is ClusterConnectionState.Pairing ->
                                GhostButton("Cancel", onClick = viewModel::disconnect, icon = Icons.Filled.Close, modifier = Modifier.fillMaxWidth())
                            is ClusterConnectionState.Connected ->
                                GhostButton("Disconnect", onClick = viewModel::disconnect, icon = Icons.Filled.LinkOff, modifier = Modifier.fillMaxWidth())
                            ClusterConnectionState.Disconnected, is ClusterConnectionState.Error -> {
                                GoldButton("Scan for cluster", onClick = viewModel::scan, icon = Icons.AutoMirrored.Filled.BluetoothSearching, modifier = Modifier.fillMaxWidth())
                                state.remembered?.let { (address, name) ->
                                    GhostButton("Connect to ${name ?: address}", onClick = { viewModel.connect(address) }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }

            val showDevices = c == ClusterConnectionState.Scanning ||
                (state.devices.isNotEmpty() && (c == ClusterConnectionState.Disconnected || c is ClusterConnectionState.Error))
            if (showDevices) {
                Spacer(Modifier.height(16.dp))
                VcCard(Modifier.fillMaxWidth()) {
                    SectionLabel("Paired and nearby clusters")
                    Spacer(Modifier.height(6.dp))
                    if (state.devices.isEmpty()) {
                        Text(
                            if (c == ClusterConnectionState.Scanning) "Searching for \"${state.ble.deviceName}\"…"
                            else "No cluster found. Check that the Raspberry Pi is powered and advertising \"${state.ble.deviceName}\", " +
                                "or that the service UUID in Settings matches.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VcColors.TextSecondary,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    state.devices.forEachIndexed { i, d ->
                        if (i > 0) HorizontalDivider(color = VcColors.OutlineSoft)
                        DeviceRow(d) { viewModel.connect(d.address) }
                    }
                }
            }

            if (c is ClusterConnectionState.Connected) {
                Spacer(Modifier.height(16.dp))
                VcCard(Modifier.fillMaxWidth()) {
                    SectionLabel("Link")
                    Spacer(Modifier.height(6.dp))
                    InfoRow("Device", c.deviceName ?: "—")
                    InfoRow("Address", c.address)
                    InfoRow("Bonded", if (c.bonded) "Yes" else "No", valueColor = if (c.bonded) VcColors.Positive else VcColors.Warning)
                    InfoRow("MTU", "${c.mtu} · ${stats.payloadPerFragment}-byte fragments + 12-byte header")
                    InfoRow(
                        "Authorization",
                        when {
                            stats.authorizationDenied -> "Refused by cluster"
                            ready -> "Sending"
                            else -> "Waiting for cluster…"
                        },
                        valueColor = when {
                            stats.authorizationDenied -> VcColors.Negative
                            ready -> VcColors.Positive
                            else -> VcColors.Warning
                        },
                    )
                    if (stats.authorizationDenied) {
                        Text(
                            "The Pi only accepts the bonded phone selected for navigation. Select this phone on the cluster touchscreen, then wait a few seconds.",
                            style = MaterialTheme.typography.bodySmall,
                            color = VcColors.Warning,
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                VcCard(Modifier.fillMaxWidth()) {
                    SectionLabel("Cluster data (protocol v1)")
                    Spacer(Modifier.height(6.dp))
                    if (!state.ble.liveUpdates) {
                        InfoRow("Streaming", "Off (Settings)", valueColor = VcColors.Warning)
                    }
                    InfoRow(
                        "Position (type 1)",
                        bridge.positionHold ?: ago(stats.lastPositionAtMs, now),
                        valueColor = freshness(stats.lastPositionAtMs, now, bridge.positionHold != null),
                    )
                    InfoRow(
                        "Navigation (type 2)",
                        ago(stats.lastNavigationAtMs, now) + if (bridge.navigationActive) " · active" else " · inactive",
                        valueColor = freshness(stats.lastNavigationAtMs, now, false),
                    )
                    InfoRow(
                        "Route (type 3)",
                        when {
                            stats.routeId == null -> "No route"
                            stats.routeFragmentsSent < stats.routeFragmentsTotal -> "${stats.routeId}: ${stats.routeFragmentsSent}/${stats.routeFragmentsTotal} fragments"
                            else -> "${stats.routeId}: sent ${ago(stats.lastRouteAtMs, now)}"
                        },
                    )
                    InfoRow("Sent", "${stats.positionsSent} positions · ${stats.navigationsSent} navigation · ${stats.routesSent} routes")
                    if (stats.writeFailures > 0) {
                        InfoRow("Write failures", stats.writeFailures.toString(), valueColor = VcColors.Warning)
                    }
                    stats.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = VcColors.Warning) }
                    Text(
                        "Writes are acknowledged by Bluetooth only. The cluster has no application-level reply.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VcColors.TextMuted,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            if (log.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                VcCard(Modifier.fillMaxWidth()) {
                    SectionLabel("Live traffic")
                    Spacer(Modifier.height(8.dp))
                    log.forEach { LogLine(it) }
                }
            }

            Spacer(Modifier.height(16.dp))
            VcCard(Modifier.fillMaxWidth()) {
                SectionLabel("Target device")
                Spacer(Modifier.height(8.dp))
                InfoRow("Advertised name", state.ble.deviceName)
                InfoRow("Service", state.ble.serviceUuid)
                InfoRow("Position (1)", state.ble.positionUuid)
                InfoRow("Navigation (2)", state.ble.navigationUuid)
                InfoRow("Route (3)", state.ble.routeUuid)
                InfoRow("Telemetry / control", "Reserved on the Pi; not used")
                InfoRow("Requested MTU", state.ble.requestedMtu.toString())
                state.remembered?.let { (address, name) -> InfoRow("Remembered", "${name ?: "Cluster"} · $address") }
                Spacer(Modifier.height(12.dp))
                GhostButton("Edit BLE settings", onClick = onOpenSettings, icon = Icons.Filled.Tune, modifier = Modifier.fillMaxWidth())
                if (state.remembered != null) {
                    TextButton(onClick = viewModel::forget, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.BluetoothDisabled, null, tint = VcColors.TextSecondary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Forget remembered cluster", color = VcColors.TextSecondary)
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

@Composable
private fun DeviceRow(d: ClusterDevice, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Color.Transparent) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(VcColors.CharcoalHigh, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.DeveloperBoard, null, tint = VcColors.Gold, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name ?: "Unnamed device", style = MaterialTheme.typography.titleMedium, color = VcColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    d.address + if (d.savedPairing) " · Paired" else " · Not paired",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (d.advertisesService) VcColors.Gold else VcColors.TextSecondary,
                )
            }
            if (d.rssi != Int.MIN_VALUE) Column(horizontalAlignment = Alignment.End) {
                Icon(
                    when {
                        d.rssi >= -65 -> Icons.Filled.SignalCellularAlt
                        d.rssi >= -80 -> Icons.Filled.SignalCellularAlt2Bar
                        else -> Icons.Filled.SignalCellularAlt1Bar
                    },
                    contentDescription = "Signal ${d.rssi} dBm",
                    tint = VcColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Text("${d.rssi} dBm", style = MaterialTheme.typography.labelSmall, color = VcColors.TextMuted)
            }
        }
    }
}

private fun ago(atMs: Long?, now: Long): String {
    if (atMs == null) return "Not sent yet"
    val s = ((now - atMs) / 1000).coerceAtLeast(0)
    return if (s < 1) "just now" else "$s s ago"
}

/** Green while comfortably inside the Pi's 5 s freshness window, amber near it, red beyond. */
private fun freshness(atMs: Long?, now: Long, held: Boolean) = when {
    held || atMs == null -> VcColors.Warning
    now - atMs < 3_000 -> VcColors.Positive
    now - atMs < 5_000 -> VcColors.Warning
    else -> VcColors.Negative
}

@Composable
private fun VehiclePanel(s:com.visteon.connect.bluetooth.ble.BoardState, change:(Int,Int)->Unit) {
    val button=MaterialTheme.typography.labelLarge
    VcCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(10.dp)) {
            SectionLabel("Vehicle")
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                for((label,value) in listOf("Battery" to s.battery,"Fuel" to s.fuel,"Temp" to s.temp)) {
                    Column {
                        Text(label,style=MaterialTheme.typography.bodySmall,color=VcColors.TextSecondary)
                        Text(value?.let { kotlin.math.floor(it+0.5).toInt().toString() +
                            (if(label=="Temp") "°C" else "%") } ?: "—",style=MaterialTheme.typography.titleLarge)
                    }
                }
            }
            if(s.note.isNotEmpty()) Text(s.note,style=MaterialTheme.typography.bodySmall,color=VcColors.TextSecondary)
            if(s.online) {
                @Composable fun control(label:String,op:Int,v:Int,enabled:Boolean=true) {
                    androidx.compose.material3.OutlinedButton(enabled=enabled,onClick={change(op,v)}) {
                        Text(label,style=button)
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    control(if(s.flag(1)) "Voice off" else "Voice on",1,if(s.flag(1)) 0 else 1)
                    control(if(s.flag(2)) "Bluetooth" else "AUX",4,if(s.flag(2)) 0 else 1)
                }
                val vol=s.volume
                if(vol!=null) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        control(if(s.flag(4)) "Unmute" else "Mute",3,if(s.flag(4)) 0 else 1)
                        control("−",2,-5)
                        Text("$vol%")
                        control("+",2,5)
                    }
                } else Text("Speaker unavailable",style=button)
                if(s.flag(16)) Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    control("Prev",7,1)
                    control(if(s.flag(32)) "Pause" else "Play",5,if(s.flag(32)) 0 else 1)
                    control("Next",6,1)
                }
            }
        }
    }
}
