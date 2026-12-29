package com.visteon.connect.domain.protocol

import com.visteon.connect.domain.guidance.GuidanceRepository
import com.visteon.connect.domain.guidance.GuidanceStatus
import com.visteon.connect.domain.model.BleSettings
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.model.Route
import com.visteon.connect.domain.model.TripPhase
import com.visteon.connect.domain.repository.ClusterRepository
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the bridge is doing, for the Cluster screen. */
data class PiBridgeState(
    val running: Boolean = false,
    /** Route ID shared by the active navigation and its geometry. */
    val routeId: String? = null,
    val navigationActive: Boolean = false,
    /** Why the last position wasn't sent, e.g. no fresh GPS fix. */
    val positionHold: String? = null,
)

/**
 * Feeds the Raspberry Pi cluster per BLE_PROTOCOL.md while the BLE link is ready:
 *
 * - **Position (type 1)** every [BleSettings.updateIntervalMs] (1 s default), only from a fresh real
 *   GPS fix (≤ [MAX_FIX_AGE_MS] old). Never fabricated: without a fix nothing is sent and the Pi
 *   marks position stale after 5 s.
 * - **Navigation (type 2)** on the same period: active with route_id, maneuver, street, distances and
 *   time while guiding; otherwise inactive (cancellation, which clears the Pi's stored route).
 * - **Route (type 3)** geometry when a route is created, on every reroute (new route ID), and again
 *   after each reconnect (same ID, since the Pi resets its state on reconnect). Not on heartbeats.
 *
 * Sequence numbers are strictly increasing per type and never reset, also across reconnects and
 * app restarts (they follow the wall clock), so the Pi never rejects them as old. Timestamps are
 * the current epoch milliseconds for every message.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PiClusterBridge(
    private val scope: CoroutineScope,
    private val cluster: ClusterRepository,
    private val guidance: GuidanceRepository,
    private val trip: TripRepository,
    private val location: LocationRepository,
    private val settings: SettingsRepository,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Monotonic clock in the same base as [LocationFix.elapsedRealtimeMs]. */
    private val elapsedMs: () -> Long,
) {
    private val _state = MutableStateFlow(PiBridgeState())
    val state: StateFlow<PiBridgeState> = _state.asStateFlow()

    private val positionSequence = Sequencer(nowMs)
    private val navigationSequence = Sequencer(nowMs)

    /** Route ID per route object; a reroute is a new Route, so it gets a new ID. */
    private var routeRef: Route? = null
    private var routeId: String? = null
    private var routeCounter = 0

    @Volatile private var latestFix: LocationFix? = null

    fun start() {
        scope.launch {
            combine(
                cluster.linkReady,
                settings.settings.map { it.ble.liveUpdates to it.ble.updateIntervalMs }.distinctUntilChanged(),
            ) { ready, cfg -> ready to cfg }
                .collectLatest { (ready, cfg) ->
                    val (live, interval) = cfg
                    if (ready && live) {
                        _state.update { it.copy(running = true) }
                        try {
                            runSession(interval.toLong().coerceIn(500, 2_000))
                        } finally {
                            _state.update { it.copy(running = false) }
                        }
                    }
                }
        }
    }

    private suspend fun runSession(intervalMs: Long) = coroutineScope {
        // New link: the Pi has reset its state, so the current route must be sent again.
        sessionSentRoute = null
        // Real GPS while the cluster is linked (1 Hz). Stops when the link drops.
        if (location.hasPermission()) {
            launch { location.updates(LocationProfile.MAP).catch { }.collect { latestFix = it } }
        }
        // Route geometry as soon as a route is created or replaced (reroute), not only on the next tick.
        launch {
            trip.state
                .map { t -> t.route.takeIf { t.phase == TripPhase.ACTIVE } }
                .distinctUntilChanged { a, b -> a === b }
                .collect { syncRoute() }
        }
        // Heartbeat: fresh position + navigation every interval.
        while (isActive) {
            tick()
            delay(intervalMs)
        }
    }

    /** The route already sent on the current link (null after each reconnect). */
    private var sessionSentRoute: Route? = null

    /** Assigns route IDs and sends geometry exactly once per route per link. */
    @Synchronized
    private fun syncRoute() {
        val t = trip.state.value
        val route = t.route.takeIf { t.phase == TripPhase.ACTIVE }
        if (route == null) {
            routeRef = null
            routeId = null
            sessionSentRoute = null
            _state.update { it.copy(routeId = null) }
            return
        }
        if (route !== routeRef) {
            routeRef = route
            routeId = "vc-${nowMs().toString(36)}-${++routeCounter}"
        }
        if (route === sessionSentRoute) return
        val id = routeId!!
        val geometry = PiProtocol.fitRouteGeometry(id, route.geometry) ?: return
        if (cluster.sendRoute(id, PiProtocol.route(id, geometry))) sessionSentRoute = route
        _state.update { it.copy(routeId = id) }
    }

    /** One heartbeat. Internal for tests. */
    internal fun tick() {
        syncRoute()
        val now = nowMs()

        // Type 1: only a fresh, real fix; prefer guidance's high-accuracy fix while navigating.
        val fix = listOfNotNull(guidance.state.value.fix, latestFix).maxByOrNull { it.elapsedRealtimeMs }
        val age = fix?.let { elapsedMs() - it.elapsedRealtimeMs }
        if (fix != null && age != null && age in 0..MAX_FIX_AGE_MS) {
            cluster.sendRealtime(PiProtocol.MessageType.POSITION, PiProtocol.position(positionSequence.next(), now, fix))
            _state.update { it.copy(positionHold = null) }
        } else {
            _state.update { it.copy(positionHold = if (fix == null) "Waiting for GPS" else "GPS fix too old") }
        }

        // Type 2: active guidance for the route whose geometry we send, otherwise cancellation.
        val g = guidance.state.value
        val p = g.progress
        val id = routeId
        val tripActive = trip.state.value.phase == TripPhase.ACTIVE
        val guiding = g.status == GuidanceStatus.NAVIGATING || g.status == GuidanceStatus.OFF_ROUTE || g.status == GuidanceStatus.REROUTING
        when {
            tripActive && guiding && p != null && id != null -> {
                cluster.sendRealtime(
                    PiProtocol.MessageType.NAVIGATION,
                    PiProtocol.navigationActive(
                        sequence = navigationSequence.next(),
                        timestampMs = now,
                        routeId = id,
                        maneuver = PiProtocol.maneuver(p.upcoming.kind),
                        street = p.upcoming.streetNames.firstOrNull().orEmpty(),
                        distanceM = p.distanceToUpcomingM,
                        remainingM = p.remainingDistanceM,
                        remainingTimeS = p.remainingDurationS,
                    ),
                )
                _state.update { it.copy(navigationActive = true) }
            }
            // Trip started but no real progress yet (no GPS fix): send nothing. A cancellation here
            // would clear the geometry we just sent; inventing guidance values is not allowed.
            // (Includes the instant after Start, before guidance has switched from IDLE.)
            tripActive && g.status != GuidanceStatus.ARRIVED -> Unit
            else -> {
                // No trip, arrived, or ended: inactive navigation; the Pi clears its stored route.
                cluster.sendRealtime(PiProtocol.MessageType.NAVIGATION, PiProtocol.navigationInactive(navigationSequence.next(), now))
                _state.update { it.copy(navigationActive = false) }
            }
        }
    }

    /** Strictly increasing, never reset: max(previous + 1, wall clock ms). */
    internal class Sequencer(private val nowMs: () -> Long) {
        private var last = 0L
        @Synchronized
        fun next(): Long {
            last = maxOf(last + 1, nowMs()).coerceAtMost(PiProtocol.MAX_SAFE_INTEGER)
            return last
        }
    }

    companion object {
        /** A fix older than this is not "fresh"; position is then held rather than repeated. */
        const val MAX_FIX_AGE_MS = 2_500L
    }
}
