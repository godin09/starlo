package com.visteon.connect.navigation.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.visteon.connect.domain.map.MapStyle
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import com.visteon.connect.domain.guidance.GuidanceRepository
import com.visteon.connect.domain.guidance.GuidanceState
import com.visteon.connect.domain.guidance.GuidanceStatus
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.visteon.connect.domain.model.TripState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn

/** Camera behaviour. Panning the map by hand drops back to [FREE]. */
enum class FollowMode { FREE, FOLLOW_HEADING, FOLLOW_NORTH }

data class CameraSnapshot(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double, val tilt: Double)

sealed interface StyleSource {
    data class Url(val url: String) : StyleSource
    /** The configured style URL needs an API key placeholder filled, but no key is set. */
    data object MissingKey : StyleSource
}

@OptIn(ExperimentalCoroutinesApi::class)
class MapViewModel(
    private val location: LocationRepository,
    private val tripRepo: TripRepository,
    private val guidanceRepo: GuidanceRepository,
    settings: SettingsRepository,
) : ViewModel() {

    /** Planned or active trip; the map draws its route. */
    val trip: StateFlow<TripState> = tripRepo.state

    /** Live turn-by-turn state from the app-scoped guidance session. */
    val guidance: StateFlow<GuidanceState> = guidanceRepo.state

    fun endTrip() = tripRepo.clear()

    fun toggleMute() = guidanceRepo.setMuted(!guidanceRepo.state.value.muted)

    private val permission = MutableStateFlow(location.hasPermission())
    val hasPermission: StateFlow<Boolean> = permission.asStateFlow()

    private val _locationError = MutableStateFlow<String?>(null)
    val locationError: StateFlow<String?> = _locationError.asStateFlow()

    /** Live fix at map rate. Stops 5 s after the screen leaves the foreground. */
    val fix: StateFlow<LocationFix?> = permission
        .flatMapLatest { granted ->
            if (!granted) emptyFlow()
            else location.updates(LocationProfile.MAP)
                .onEach { _locationError.value = null }
                .catch { e -> _locationError.value = e.message ?: "Location unavailable" }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), location.lastKnown())

    val servicesEnabled: StateFlow<Boolean> = location.locationServicesEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val style: StateFlow<StyleSource?> = settings.settings
        .map { s -> MapStyle.resolveStyleUrl(s.map)?.let { StyleSource.Url(it) } ?: StyleSource.MissingKey }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val units: StateFlow<DistanceUnit> = settings.settings
        .map { it.guidance.units }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DistanceUnit.METRIC)

    private val _followMode = MutableStateFlow(FollowMode.FOLLOW_HEADING)
    val followMode: StateFlow<FollowMode> = _followMode.asStateFlow()

    private val _styleError = MutableStateFlow<String?>(null)
    val styleError: StateFlow<String?> = _styleError.asStateFlow()

    /** Survives tab switches (the MapView itself is recreated). */
    var lastCamera: CameraSnapshot? = null
        private set

    fun onPermissionChanged(granted: Boolean) {
        permission.value = granted
    }

    /** Recentre button: free → follow with heading-up; then toggles heading-up / north-up. */
    fun onRecenterClicked() {
        _followMode.value = when (_followMode.value) {
            FollowMode.FREE -> FollowMode.FOLLOW_HEADING
            FollowMode.FOLLOW_HEADING -> FollowMode.FOLLOW_NORTH
            FollowMode.FOLLOW_NORTH -> FollowMode.FOLLOW_HEADING
        }
    }

    fun onUserPannedMap() {
        _followMode.value = FollowMode.FREE
    }

    fun onCameraIdle(snapshot: CameraSnapshot) {
        lastCamera = snapshot
    }

    fun onStyleLoaded() {
        _styleError.value = null
    }

    fun onStyleFailed(message: String) {
        _styleError.value = message
    }
    init {
        // Entering navigation: drive-mode camera (follow with heading-up).
        viewModelScope.launch {
            guidanceRepo.state.map { it.status != GuidanceStatus.IDLE }.distinctUntilChanged().collect { navigating ->
                if (navigating) _followMode.value = FollowMode.FOLLOW_HEADING
            }
        }
    }
}
