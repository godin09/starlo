package com.visteon.connect.navigation.guidance

import com.visteon.connect.domain.guidance.AnnouncementPlanner
import com.visteon.connect.domain.guidance.GuidanceEngine
import com.visteon.connect.domain.guidance.GuidanceRepository
import com.visteon.connect.domain.guidance.GuidanceState
import com.visteon.connect.domain.guidance.GuidanceStatus
import com.visteon.connect.domain.guidance.VoiceAnnouncer
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.model.Route
import com.visteon.connect.domain.model.TripPhase
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.RoutingRepository
import com.visteon.connect.domain.repository.ServiceException
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Runs turn-by-turn guidance for the whole app while a trip is ACTIVE:
 * high-accuracy location → [GuidanceEngine] → state, voice prompts and rerouting.
 *
 * It lives in the application scope, so guidance continues when the user switches tabs.
 * [GuidanceService] keeps the process in the foreground (and location allowed) while the screen is off.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GuidanceSession(
    private val scope: CoroutineScope,
    private val trip: TripRepository,
    private val location: LocationRepository,
    private val routing: RoutingRepository,
    private val settings: SettingsRepository,
    private val voice: VoiceAnnouncer,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : GuidanceRepository {

    private val _state = MutableStateFlow(GuidanceState())
    override val state: StateFlow<GuidanceState> = _state.asStateFlow()

    /** True while a trip is active. Derived directly from trip state so it is correct immediately (drives the foreground service). */
    val tripActive: Flow<Boolean> = trip.state.map { it.phase == TripPhase.ACTIVE }.distinctUntilChanged()

    fun endTrip() = trip.clear()

    private var rerouteJob: Job? = null
    private var lastRerouteAtMs = 0L

    fun start() {
        scope.launch {
            var initial=true
            settings.settings.map { it.guidance.voiceEnabled }.distinctUntilChanged().collectLatest { enabled ->
                if (!initial || !enabled) setMuted(!enabled)
                initial=false
            }
        }
        scope.launch {
            // Keyed on the trip: a new Start restarts guidance, even for the same place; a reroute doesn't.
            trip.state.map { t -> if (t.phase == TripPhase.ACTIVE) t.tripId to t.destination else null }.distinctUntilChanged().collectLatest { active ->
                rerouteJob?.cancel()
                if (active != null) runGuidance() else {
                    voice.stop()
                    _state.value = GuidanceState(muted = _state.value.muted)
                }
            }
        }
    }

    var onUserMute: (Boolean) -> Unit = {}
    override fun setMuted(muted: Boolean) {
        applyRemoteMute(muted)
        onUserMute(muted)
    }

    fun applyRemoteMute(muted: Boolean) {
        _state.update { it.copy(muted = muted) }
        if (muted) voice.stop()
    }

    private suspend fun runGuidance() {
        // Before anything suspends: drop the previous trip's progress or ARRIVED status, which the cluster
        // bridge would otherwise send against the new route (ARRIVED would make the Pi clear it).
        _state.update { GuidanceState(status = GuidanceStatus.NAVIGATING, muted = it.muted, units = it.units) }
        val cfg = settings.settings.first()
        if (!cfg.guidance.voiceEnabled && !_state.value.muted) setMuted(true)
        val planner = AnnouncementPlanner(cfg.guidance.units)
        var engine: GuidanceEngine? = null
        var routeRef: Route? = null
        var joinAnnounced = false
        val destination = trip.state.value.destination
        _state.value = GuidanceState(
            status = GuidanceStatus.NAVIGATING,
            muted = _state.value.muted || !cfg.guidance.voiceEnabled,
            destinationName = destination?.name,
            units = cfg.guidance.units,
            remainingGeometry = trip.state.value.route?.geometry.orEmpty(),
        )
        if (destination == null) return

        // `firstOrNull { }` ends collection (and GPS updates) on arrival; null if the stream ends (permission revoked).
        location.updates(LocationProfile.NAVIGATION)
            .catch { e -> _state.update { it.copy(message = e.message ?: "Location unavailable") } }
            .firstOrNull { fix ->
                val route = trip.state.value.route ?: return@firstOrNull false
                if (route !== routeRef) {
                    val rerouted = routeRef != null
                    engine = GuidanceEngine(route, destination.point)
                    planner.onNewRoute(rerouted)
                    routeRef = route
                }
                val e = engine!!
                val u = e.update(fix)
                val status = when {
                    u.arrived -> GuidanceStatus.ARRIVED
                    rerouteJob?.isActive == true -> GuidanceStatus.REROUTING
                    u.offRoute -> GuidanceStatus.OFF_ROUTE
                    else -> GuidanceStatus.NAVIGATING
                }
                _state.update {
                    it.copy(
                        status = status,
                        progress = u.progress,
                        fix = fix,
                        remainingGeometry = e.remainingGeometry(u.progress),
                        message = if (status == GuidanceStatus.NAVIGATING) null else it.message,
                    )
                }

                when {
                    u.arrived -> say(planner.arrival(destination.name))
                    u.offRoute -> maybeReroute(fix)
                    // Turn prompts would be wrong before the route is reached; say where to go, once.
                    u.progress.joining -> if (!joinAnnounced) {
                        joinAnnounced = true
                        say("Head to the route.")
                    }
                    else -> say(planner.next(route, u.progress, fix.speedMps))
                }
                u.arrived
            }
    }

    private fun maybeReroute(fix: LocationFix) {
        if (rerouteJob?.isActive == true) return
        val now = nowMs()
        if (now - lastRerouteAtMs < MIN_REROUTE_INTERVAL_MS) return
        val destination = trip.state.value.destination ?: return
        lastRerouteAtMs = now
        say("Rerouting.")
        rerouteJob = scope.launch {
            _state.update { it.copy(status = GuidanceStatus.REROUTING, message = null) }
            try {
                val bearing = fix.bearingDeg?.takeIf { (fix.speedMps ?: 0f) > 3f }
                val route = routing.route(fix.point, bearing, destination.point, alternates = 0).first()
                // Only apply if the trip is still the same one.
                trip.update { t -> if (t.phase == TripPhase.ACTIVE && t.destination == destination) t.copy(routes = listOf(route), selectedRoute = 0) else t }
                _state.update { it.copy(status = GuidanceStatus.NAVIGATING, remainingGeometry = route.geometry) }
            } catch (e: ServiceException) {
                _state.update { it.copy(status = GuidanceStatus.OFF_ROUTE, message = "Couldn't reroute: ${e.message}") }
            }
        }
    }

    private fun say(text: String?) {
        if (text.isNullOrBlank() || _state.value.muted) return
        voice.speak(text)
    }

    companion object {
        /** Avoid hammering the routing server while GPS settles after leaving the route. */
        const val MIN_REROUTE_INTERVAL_MS = 10_000L
    }
}
