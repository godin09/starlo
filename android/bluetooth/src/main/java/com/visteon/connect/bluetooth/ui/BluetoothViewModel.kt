package com.visteon.connect.bluetooth.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.visteon.connect.domain.model.BleLogEntry
import com.visteon.connect.domain.model.BleSettings
import com.visteon.connect.domain.model.ClusterConnectionState
import com.visteon.connect.domain.model.ClusterDevice
import com.visteon.connect.domain.model.LinkStats
import com.visteon.connect.domain.protocol.PiBridgeState
import com.visteon.connect.domain.repository.ClusterRepository
import com.visteon.connect.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class BluetoothUiState(
    val connection: ClusterConnectionState,
    val ble: BleSettings,
    val devices: List<ClusterDevice> = emptyList(),
    val remembered: Pair<String, String?>? = null,
)

class BluetoothViewModel(
    private val cluster: ClusterRepository,
    settingsRepo: SettingsRepository,
    /** What the navigation bridge is sending (route ID, GPS hold reason). */
    val bridge: StateFlow<PiBridgeState>,
) : ViewModel() {

    val state: StateFlow<BluetoothUiState> =
        combine(
            cluster.connectionState,
            settingsRepo.settings.map { it.ble },
            cluster.scanResults,
            cluster.rememberedDevice,
        ) { c, ble, devices, remembered -> BluetoothUiState(c, ble, devices, remembered) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                BluetoothUiState(cluster.connectionState.value, settingsRepo.defaults.ble),
            )

    private val syncLink=(cluster as? com.visteon.connect.bluetooth.AndroidClusterRepository)?.syncLink
    val board=syncLink?.state ?: kotlinx.coroutines.flow.MutableStateFlow(com.visteon.connect.bluetooth.ble.BoardState())
    fun change(op:Int,value:Int) {
        syncLink?.press(op,value)
    }
    val linkReady: StateFlow<Boolean> = cluster.linkReady
    val stats: StateFlow<LinkStats> = cluster.linkStats

    /** Most recent link traffic and events, newest last. */
    val log: StateFlow<List<BleLogEntry>> = cluster.log
        .map { it.takeLast(12) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun refresh() = cluster.refresh()
    fun scan() = cluster.startScan()
    fun stopScan() = cluster.stopScan()
    fun connect(address: String) = cluster.connect(address)
    fun disconnect() = cluster.disconnect()
    fun forget() = cluster.forget()
}
