package com.visteon.connect.navigation.route

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.visteon.connect.domain.map.MapStyle
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.model.TripPhase
import com.visteon.connect.domain.model.TripState
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.RoutingRepository
import com.visteon.connect.domain.repository.ServiceException
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Plans a route in a separate draft ([plan]). The active trip ([activeTrip]) drives guidance and the BLE
 * cluster link, so browsing, replanning or leaving this screen must never change it: only [start] does.
 */
class RoutePlanningViewModel(
    private val plan: TripRepository,
    private val activeTrip: TripRepository,
    private val routing: RoutingRepository,
    private val location: LocationRepository,
    settings: SettingsRepository,
) : ViewModel() {

    val state: StateFlow<TripState> = plan.state

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    val units: StateFlow<DistanceUnit> = settings.settings.map { it.guidance.units }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DistanceUnit.METRIC)

    val styleUrl: StateFlow<String?> = settings.settings.map { MapStyle.resolveStyleUrl(it.map) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val fix: StateFlow<LocationFix?> =
        (if (location.hasPermission()) location.updates(LocationProfile.DASHBOARD).catch { } else emptyFlow())
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), location.lastKnown())

    private var planJob: Job? = null

    init {
        val s = plan.state.value
        if (s.destination != null && s.routes.isEmpty()) plan()
    }

    fun plan() {
        val destination = plan.state.value.destination ?: return
        planJob?.cancel()
        planJob = viewModelScope.launch {
            _loading.value = true
            plan.update { it.copy(phase = TripPhase.PLANNING, error = null) }
            try {
                val origin = currentFix()
                    ?: throw ServiceException(
                        if (!location.hasPermission()) "Allow location access to plan a route from where you are"
                        else "Waiting for your location. Make sure Location is on and try again",
                    )
                // Start in the direction of travel when actually moving (> ~10 km/h).
                val bearing = origin.bearingDeg?.takeIf { (origin.speedMps ?: 0f) > 3f }
                val routes = routing.route(origin.point, bearing, destination.point, alternates = 2)
                plan.update {
                    it.copy(phase = TripPhase.PREVIEW, origin = origin.point, routes = routes, selectedRoute = 0, error = null)
                }
            } catch (e: ServiceException) {
                plan.update { it.copy(error = e.message) }
            } finally {
                _loading.value = false
            }
        }
    }

    /** A fresh-enough cached fix, or wait briefly for a new one. */
    private suspend fun currentFix(): LocationFix? {
        if (!location.hasPermission()) return null
        val cached = location.lastKnown()
        if (cached != null && cached.ageMs(SystemClock.elapsedRealtime()) < 120_000) return cached
        return withTimeoutOrNull(20_000) {
            runCatching { location.updates(LocationProfile.MAP).first() }.getOrNull()
        } ?: cached
    }

    fun selectRoute(index: Int) {
        plan.update { if (index in it.routes.indices) it.copy(selectedRoute = index) else it }
    }

    fun start() {
        val draft = plan.state.value
        if (draft.route != null) activeTrip.update { draft.copy(tripId = System.nanoTime(), phase = TripPhase.ACTIVE, error = null) }
    }

    /** Discards the draft. A trip that is already running keeps running. */
    fun cancel() {
        planJob?.cancel()
        plan.clear()
    }
}
