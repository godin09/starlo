package com.visteon.connect.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.visteon.connect.domain.guidance.GuidanceRepository
import com.visteon.connect.domain.guidance.GuidanceState
import com.visteon.connect.domain.model.ClusterConnectionState
import com.visteon.connect.domain.model.LinkStats
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.repository.ClusterRepository
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class HomeUiState(
    val connection: ClusterConnectionState,
    val clusterName: String,
    val voiceGuidance: Boolean,
    val routingHost: String,
    val units: DistanceUnit,
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val cluster: ClusterRepository,
    private val location: LocationRepository,
    guidanceRepo: GuidanceRepository,
    settings: SettingsRepository,
) : ViewModel() {

    /** Whether the BLE link to the Pi is authorized-ready, and what it has sent. */
    val linkReady: StateFlow<Boolean> = cluster.linkReady
    val linkStats: StateFlow<LinkStats> = cluster.linkStats

    /** Active turn-by-turn guidance, shown on the dashboard while navigating. */
    val guidance: StateFlow<GuidanceState> = guidanceRepo.state

    val state: StateFlow<HomeUiState> =
        combine(cluster.connectionState, settings.settings) { c, s ->
            HomeUiState(
                connection = c,
                clusterName = s.ble.deviceName,
                voiceGuidance = s.guidance.voiceEnabled,
                routingHost = s.routing.valhallaBaseUrl.substringAfter("://").substringBefore('/'),
                units = s.guidance.units,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            HomeUiState(
                connection = cluster.connectionState.value,
                clusterName = settings.defaults.ble.deviceName,
                voiceGuidance = settings.defaults.guidance.voiceEnabled,
                routingHost = "",
                units = settings.defaults.guidance.units,
            ),
        )

    private val permission = MutableStateFlow(location.hasPermission())

    /** Low-power dashboard fixes (5 s / 10 m); stops when Home isn't visible. */
    val fix: StateFlow<LocationFix?> = permission
        .flatMapLatest { if (it) location.updates(LocationProfile.DASHBOARD).catch { } else emptyFlow() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), location.lastKnown())

    val locationServicesEnabled: StateFlow<Boolean> = location.locationServicesEnabled
        .map { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun onLocationPermissionChanged(granted: Boolean) {
        permission.value = granted
    }

    fun refresh() = cluster.refresh()
}
