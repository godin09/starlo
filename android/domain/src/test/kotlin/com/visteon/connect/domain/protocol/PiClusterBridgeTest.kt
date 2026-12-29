package com.visteon.connect.domain.protocol

import com.visteon.connect.domain.geo.Geo
import com.visteon.connect.domain.guidance.GuidanceRepository
import com.visteon.connect.domain.guidance.GuidanceState
import com.visteon.connect.domain.guidance.GuidanceStatus
import com.visteon.connect.domain.guidance.RouteProgress
import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.model.BleLogEntry
import com.visteon.connect.domain.model.ClusterConnectionState
import com.visteon.connect.domain.model.ClusterDevice
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.GeocoderSettings
import com.visteon.connect.domain.model.LinkStats
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.model.Maneuver
import com.visteon.connect.domain.model.ManeuverKind
import com.visteon.connect.domain.model.MapSettings
import com.visteon.connect.domain.model.Place
import com.visteon.connect.domain.model.Route
import com.visteon.connect.domain.model.RoutingSettings
import com.visteon.connect.domain.model.TripPhase
import com.visteon.connect.domain.model.TripState
import com.visteon.connect.domain.repository.ClusterRepository
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bridge's output goes through the real packet encoder and the ported Pi receive path
 * ([PiReference]): codec → schema → navigation state, on a shared virtual clock. "Accepted"
 * below means the Pi's own logic would accept it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PiClusterBridgeTest {

    private val epoch0 = 1_800_000_000_000L

    /** Fake transport: encodes like the real one and feeds the Pi reference receiver immediately. */
    private inner class PiLink(private val clock: () -> Long) : ClusterRepository {
        val codec = PiReference.Codec(clock)
        val pi = PiReference.NavigationState(clock)
        val sent = mutableListOf<Pair<Int, String>>()
        private var messageId = 100L
        var mtu = 247
        override val linkReady = MutableStateFlow(false)
        override val linkStats: StateFlow<LinkStats> = MutableStateFlow(LinkStats())

        private fun deliver(type: PiProtocol.MessageType, json: String): Boolean {
            if (!linkReady.value) return false
            sent += type.code to json
            PiProtocol.encode(type, messageId++, json.toByteArray(), PiProtocol.payloadSizeForMtu(mtu)).forEach { p ->
                codec.receive("phone", type.code, p) { t, o -> pi.accept(t, o) }
            }
            return true
        }

        override fun sendRealtime(type: PiProtocol.MessageType, json: String) = deliver(type, json)
        override fun sendRoute(routeId: String, json: String) = deliver(PiProtocol.MessageType.ROUTE, json)
        fun dropLink() {
            linkReady.value = false
            pi.clear() // the Pi resets state when the authorized peer disconnects
        }

        override val connectionState = MutableStateFlow<ClusterConnectionState>(ClusterConnectionState.Disconnected)
        override fun refresh() = Unit
        override val scanResults: StateFlow<List<ClusterDevice>> = MutableStateFlow(emptyList())
        override fun startScan() = Unit
        override fun stopScan() = Unit
        override fun connect(address: String) = Unit
        override fun disconnect() = Unit
        override fun forget() = Unit
        override val rememberedDevice: StateFlow<Pair<String, String?>?> = MutableStateFlow(null)
        override val log: StateFlow<List<BleLogEntry>> = MutableStateFlow(emptyList())
        fun types() = sent.map { it.first }
    }

    private class FakeGuidance : GuidanceRepository {
        override val state = MutableStateFlow(GuidanceState())
        override fun setMuted(muted: Boolean) = Unit
    }

    private class FakeTrip : TripRepository {
        override val state = MutableStateFlow(TripState())
        override fun update(transform: (TripState) -> TripState) = state.update(transform)
        override fun clear() {
            state.value = TripState()
        }
    }

    private class FakeLocation : LocationRepository {
        override fun hasPermission() = false // fixes come from guidance in these tests
        override val locationServicesEnabled: Flow<Boolean> = flowOf(true)
        override fun updates(profile: LocationProfile): Flow<LocationFix> = emptyFlow()
        override fun lastKnown(): LocationFix? = null
    }

    private class FakeSettings(interval: Int = 1_000) : SettingsRepository {
        override val defaults = AppSettings(MapSettings("https://m"), GeocoderSettings("https://g"), RoutingSettings("https://v"))
        override val settings = MutableStateFlow(defaults.copy(ble = defaults.ble.copy(updateIntervalMs = interval)))
        override suspend fun save(settings: AppSettings) = Unit
        override suspend fun resetToDefaults() = Unit
    }

    private val line = (0..20).map { GeoPoint(11.0168 + it * 0.0005, 76.9558) }
    private fun route(points: List<GeoPoint> = line) = Route(
        geometry = points,
        distanceM = points.zipWithNext().sumOf { (a, b) -> Geo.distanceM(a, b) },
        durationS = 300.0,
        maneuvers = listOf(
            Maneuver(ManeuverKind.DEPART, "Head north.", null, null, null, listOf("Avinashi Road"), 500.0, 60.0, 0, 10),
            Maneuver(ManeuverKind.RIGHT, "Turn right onto Race Course Road.", null, null, null, listOf("Race Course Road"), 600.0, 240.0, 10, 20),
            Maneuver(ManeuverKind.ARRIVE, "Arrive.", null, null, null, emptyList(), 0.0, 0.0, 20, 20),
        ),
        summary = "test",
    )

    private fun progress(r: Route, toTurn: Double) = RouteProgress(
        snappedPoint = r.geometry[2], routeBearingDeg = 0.0, distanceFromRouteM = 3.0, distanceAlongM = 100.0,
        remainingDistanceM = 1100.0, remainingDurationS = 280.0, upcomingIndex = 1, upcoming = r.maneuvers[1],
        following = r.maneuvers[2], distanceToUpcomingM = toTurn, upcomingToFollowingM = 600.0, segmentIndex = 2,
    )

    private inner class Env(scope: TestScope, interval: Int = 1_000) {
        var wall = epoch0
        var mono = 50_000L
        val link = PiLink { wall }
        val guidance = FakeGuidance()
        val trip = FakeTrip()
        val bridge = PiClusterBridge(scope.backgroundScope, link, guidance, trip, FakeLocation(), FakeSettings(interval), { wall }, { mono })

        fun fix(ageMs: Long = 200, heading: Float? = 12f) =
            LocationFix(11.0172, 76.9558, 4f, 13.9f, heading, null, "fused", wall - ageMs, mono - ageMs)

        fun guide(status: GuidanceStatus, p: RouteProgress?, fix: LocationFix? = fix()) {
            guidance.state.value = GuidanceState(status = status, progress = p, fix = fix)
        }

        fun startTrip(r: Route) {
            trip.state.value = TripState(phase = TripPhase.ACTIVE, destination = Place("p", "Race Course", "", r.geometry.last()), routes = listOf(r))
        }
    }

    private fun TestScope.advance(env: Env, ms: Long) {
        env.wall += ms
        env.mono += ms
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun idleLinkSendsFreshPositionAndCancellationEverySecond() = runTest(StandardTestDispatcher()) {
        val e = Env(this)
        e.guide(GuidanceStatus.IDLE, null)
        e.bridge.start()
        e.link.linkReady.value = true
        runCurrent()
        repeat(3) { e.guide(GuidanceStatus.IDLE, null, fix = e.fix(ageMs = -800)); advance(e, 1_000) }

        assertEquals(4, e.link.sent.count { it.first == 1 })
        assertEquals(4, e.link.sent.count { it.first == 2 })
        assertTrue(e.link.sent.filter { it.first == 2 }.all { it.second.contains("\"active\":false") })
        assertTrue(e.link.pi.rejections.toString(), e.link.pi.rejections.isEmpty())
        val snap = e.link.pi.snapshot(true)
        assertTrue(snap.positionValid && snap.navigationValid && !snap.navigationReady)
        // Real fix values reach the Pi
        val pos = e.link.pi.lastPosition()!!
        assertEquals("11.0172", pos["latitude"].toString())
        assertEquals("50", pos["speed_kmh"].toString()) // 13.9 m/s → 50.04 km/h, 1 decimal
    }

    @Test
    fun fullTripRouteIsReadyOnThePiAndCancelClearsIt() = runTest(StandardTestDispatcher()) {
        val e = Env(this)
        e.bridge.start()
        e.link.linkReady.value = true
        runCurrent()

        val r = route()
        e.startTrip(r)
        e.guide(GuidanceStatus.IDLE, null) // the instant after Start
        runCurrent()
        val afterRoute = e.link.sent.size
        assertEquals("geometry sent immediately on route creation", 1, e.link.types().count { it == 3 })

        advance(e, 1_000) // guidance started, but no progress yet: no cancellation, no fake guidance
        e.guide(GuidanceStatus.NAVIGATING, null)
        advance(e, 1_000)
        assertTrue(e.link.sent.drop(afterRoute).none { it.first == 2 && it.second.contains("\"active\":false") })

        e.guide(GuidanceStatus.NAVIGATING, progress(r, 420.0))
        advance(e, 1_000)
        val snap = e.link.pi.snapshot(true)
        assertTrue("route ready on Pi: ${e.link.pi.rejections}", snap.routeReady)
        assertEquals(r.geometry.size, snap.routePoints)
        val nav = e.link.pi.lastNavigation()!!
        assertEquals("\"turn_right\"", nav["maneuver"].toString())
        assertEquals("\"Race Course Road\"", nav["street"].toString())
        assertEquals("420", nav["distance_m"].toString())
        assertEquals(e.bridge.state.value.routeId, snap.routeId)

        // Geometry is not repeated on heartbeats
        repeat(5) { advance(e, 1_000) }
        assertEquals(1, e.link.types().count { it == 3 })

        // Arrival → cancellation → Pi clears the route
        e.guide(GuidanceStatus.ARRIVED, progress(r, 0.0))
        advance(e, 1_000)
        assertFalse(e.link.pi.snapshot(true).routeReady)
        assertTrue(e.link.sent.last { it.first == 2 }.second.contains("\"active\":false"))
        assertTrue(e.link.pi.rejections.toString(), e.link.pi.rejections.isEmpty())
    }

    @Test
    fun runningTripNeverSendsInactiveUntilEnded() = runTest(StandardTestDispatcher()) {
        val e = Env(this)
        e.bridge.start(); e.link.linkReady.value = true; runCurrent()
        val r = route()
        e.startTrip(r); e.guide(GuidanceStatus.NAVIGATING, progress(r, 300.0)); advance(e, 1_000)
        val before = e.link.sent.size
        fun inactive() = e.link.sent.drop(before).count { it.first == 2 && it.second.contains("\"active\":false") }

        repeat(60) { e.guide(GuidanceStatus.NAVIGATING, progress(r, 290.0)); advance(e, 1_000) }
        // Another trip started on top of the running one: new route, no cancellation in between
        val r2 = route(line.map { GeoPoint(it.latitude, it.longitude + 0.001) })
        e.startTrip(r2); e.guide(GuidanceStatus.NAVIGATING, null); advance(e, 1_000)
        e.guide(GuidanceStatus.NAVIGATING, progress(r2, 250.0)); advance(e, 1_000)
        assertEquals(0, inactive())
        assertTrue(e.link.pi.snapshot(true).routeReady)

        e.trip.clear(); e.guide(GuidanceStatus.IDLE, null); advance(e, 1_000)
        assertTrue(inactive() > 0)
        assertFalse(e.link.pi.snapshot(true).routeReady)
    }

    @Test
    fun rerouteGetsNewIdAndGeometry() = runTest(StandardTestDispatcher()) {
        val e = Env(this)
        e.bridge.start(); e.link.linkReady.value = true; runCurrent()
        val r1 = route()
        e.startTrip(r1); e.guide(GuidanceStatus.NAVIGATING, progress(r1, 300.0)); advance(e, 1_000)
        val id1 = e.bridge.state.value.routeId!!

        e.guide(GuidanceStatus.REROUTING, progress(r1, 300.0)); advance(e, 1_000)
        val r2 = route(line.map { GeoPoint(it.latitude, it.longitude + 0.001) })
        e.trip.update { it.copy(routes = listOf(r2)) }
        e.guide(GuidanceStatus.NAVIGATING, progress(r2, 250.0)); advance(e, 1_000)

        val id2 = e.bridge.state.value.routeId!!
        assertTrue(id1 != id2)
        assertEquals(2, e.link.types().count { it == 3 })
        assertEquals(id2, e.link.pi.snapshot(true).routeId)
        assertTrue(e.link.pi.rejections.toString(), e.link.pi.rejections.isEmpty())
    }

    @Test
    fun reconnectResendsRouteWithSameIdAndSequencesNeverRepeat() = runTest(StandardTestDispatcher()) {
        val e = Env(this)
        e.bridge.start(); e.link.linkReady.value = true; runCurrent()
        val r = route()
        e.startTrip(r); e.guide(GuidanceStatus.NAVIGATING, progress(r, 300.0)); advance(e, 1_000)
        val id = e.bridge.state.value.routeId
        val seqBefore = e.link.sent.filter { it.first == 1 }.maxOf { PiReference.parse(it.second)["sequence"].toString().toLong() }

        e.link.dropLink(); runCurrent()
        advance(e, 3_000)
        val sentWhileDown = e.link.sent.size
        e.guide(GuidanceStatus.NAVIGATING, progress(r, 280.0))
        e.link.linkReady.value = true; runCurrent()
        advance(e, 1_000)

        assertTrue(e.link.sent.size > sentWhileDown)
        assertEquals(2, e.link.types().count { it == 3 })
        assertEquals(id, e.bridge.state.value.routeId)
        assertTrue(e.link.pi.snapshot(true).routeReady)
        val seqAfter = e.link.sent.filter { it.first == 1 }.last().let { PiReference.parse(it.second)["sequence"].toString().toLong() }
        assertTrue(seqAfter > seqBefore)
    }

    @Test
    fun noFreshGpsMeansNoPositionAndThePiMarksItStale() = runTest(StandardTestDispatcher()) {
        val e = Env(this)
        e.guide(GuidanceStatus.IDLE, null, fix = e.fix(ageMs = 200))
        e.bridge.start(); e.link.linkReady.value = true; runCurrent()
        assertTrue(e.link.pi.snapshot(true).positionValid)

        // GPS lost: the same old fix is never re-sent as if new
        repeat(8) { advance(e, 1_000) }
        assertFalse(e.link.pi.snapshot(true).positionValid)
        assertEquals("GPS fix too old", e.bridge.state.value.positionHold)
        assertEquals(3, e.link.sent.count { it.first == 1 }) // t=0, 1, 2 s while age ≤ 2.5 s
    }

    @Test
    fun unknownHeadingIsOmittedNotZero() = runTest(StandardTestDispatcher()) {
        val e = Env(this)
        e.guide(GuidanceStatus.IDLE, null, fix = e.fix(heading = null))
        e.bridge.start(); e.link.linkReady.value = true; runCurrent()
        assertNull(e.link.pi.lastPosition()!!["heading"])
    }

    @Test
    fun refreshesBeatTheFiveSecondTimeoutEvenAtTwoSeconds() = runTest(StandardTestDispatcher()) {
        val e = Env(this, interval = 2_000)
        e.guide(GuidanceStatus.IDLE, null, fix = e.fix())
        e.bridge.start(); e.link.linkReady.value = true; runCurrent()
        repeat(10) {
            e.guide(GuidanceStatus.IDLE, null, fix = e.fix())
            advance(e, 1_000)
            val s = e.link.pi.snapshot(true)
            assertTrue("t=$it", s.positionValid && s.navigationValid)
        }
    }

    @Test
    fun sequencerIsStrictlyIncreasingAndFollowsTheClock() {
        var clock = 1_000L
        val s = PiClusterBridge.Sequencer { clock }
        assertEquals(1_000, s.next())
        assertEquals(1_001, s.next())
        clock = 900 // clock went backwards: still increasing
        assertEquals(1_002, s.next())
        clock = 5_000
        assertEquals(5_000, s.next())
        assertNotNull(s)
    }
}
