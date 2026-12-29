package com.visteon.connect.navigation.guidance

import com.visteon.connect.domain.geo.Geo
import com.visteon.connect.domain.guidance.GuidanceStatus
import com.visteon.connect.domain.guidance.VoiceAnnouncer
import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.GeocoderSettings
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
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.RoutingRepository
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session behaviour with fake location/routing/voice: a scripted drive, a detour, and mute. */
@OptIn(ExperimentalCoroutinesApi::class)
class GuidanceSessionTest {

    private fun line(from: GeoPoint, dLat: Double, dLon: Double, n: Int) =
        (0..n).map { GeoPoint(from.latitude + it * dLat, from.longitude + it * dLon) }

    private fun route(points: List<GeoPoint>): Route {
        val len = points.zipWithNext().sumOf { (a, b) -> Geo.distanceM(a, b) }
        return Route(
            geometry = points,
            distanceM = len,
            durationS = len / 10,
            maneuvers = listOf(
                Maneuver(ManeuverKind.DEPART, "Drive north.", null, "Drive north.", null, emptyList(), len, len / 10, 0, points.lastIndex),
                Maneuver(ManeuverKind.ARRIVE, "Arrive.", "Your destination is ahead.", null, null, emptyList(), 0.0, 0.0, points.lastIndex, points.lastIndex),
            ),
            summary = "test",
        )
    }

    private val dest = GeoPoint(52.01, 4.9)
    private val original = route(line(GeoPoint(52.0, 4.9), 0.001, 0.0, 10))

    private class FakeTrip(initial: TripState) : TripRepository {
        override val state = MutableStateFlow(initial)
        override fun update(transform: (TripState) -> TripState) = state.update(transform)
        override fun clear() {
            state.value = TripState()
        }
    }

    private class FakeLocation(val fixes: Channel<LocationFix>) : LocationRepository {
        var profileRequested: LocationProfile? = null
        override fun hasPermission() = true
        override val locationServicesEnabled: Flow<Boolean> = flowOf(true)
        override fun updates(profile: LocationProfile): Flow<LocationFix> {
            profileRequested = profile
            return fixes.receiveAsFlow()
        }
        override fun lastKnown(): LocationFix? = null
    }

    private class FakeRouting(val result: Route) : RoutingRepository {
        val requests = mutableListOf<GeoPoint>()
        override suspend fun route(origin: GeoPoint, originBearingDeg: Float?, destination: GeoPoint, alternates: Int): List<Route> {
            requests += origin
            return listOf(result)
        }
    }

    private class FakeSettings : SettingsRepository {
        override val defaults = AppSettings(MapSettings("https://x"), GeocoderSettings("https://x"), RoutingSettings("https://x"))
        override val settings: Flow<AppSettings> = MutableStateFlow(defaults)
        override suspend fun save(settings: AppSettings) = Unit
        override suspend fun resetToDefaults() = Unit
    }

    private class FakeVoice : VoiceAnnouncer {
        val said = mutableListOf<String>()
        override fun speak(text: String) {
            said += text
        }
        override fun stop() = Unit
    }

    private var t = 0L
    private fun fix(lat: Double, lon: Double) = LocationFix(lat, lon, 5f, 10f, 0f, null, "gps", t, t).also { t += 1_000 }

    private class Harness(
        val session: GuidanceSession,
        val trip: FakeTrip,
        val fixes: Channel<LocationFix>,
        val location: FakeLocation,
        val routing: FakeRouting,
        val voice: FakeVoice,
    )

    private fun TestScope.harness(reroute: Route): Harness {
        val trip = FakeTrip(TripState(phase = TripPhase.PREVIEW, destination = Place("p", "Dam", "", dest), routes = listOf(original)))
        val fixes = Channel<LocationFix>(Channel.UNLIMITED)
        val location = FakeLocation(fixes)
        val routing = FakeRouting(reroute)
        val voice = FakeVoice()
        var clock = 0L
        val session = GuidanceSession(backgroundScope, trip, location, routing, FakeSettings(), voice, nowMs = { clock += 20_000; clock })
        session.start()
        return Harness(session, trip, fixes, location, routing, voice)
    }

    @Test
    fun drivesRouteAndArrives() = runTest(UnconfinedTestDispatcher()) {
        val h = harness(original)
        assertEquals(GuidanceStatus.IDLE, h.session.state.value.status)

        h.trip.update { it.copy(phase = TripPhase.ACTIVE) }
        runCurrent()
        assertEquals(LocationProfile.NAVIGATION, h.location.profileRequested)

        h.fixes.send(fix(52.0, 4.9)); runCurrent()
        assertEquals(GuidanceStatus.NAVIGATING, h.session.state.value.status)
        assertEquals("Drive north.", h.voice.said.first())
        assertEquals(original.distanceM, h.session.state.value.progress!!.remainingDistanceM, 2.0)

        h.fixes.send(fix(52.005, 4.9)); runCurrent()
        assertEquals(original.distanceM / 2, h.session.state.value.progress!!.remainingDistanceM, 2.0)

        h.fixes.send(fix(52.0099, 4.9)); runCurrent()
        assertEquals(GuidanceStatus.ARRIVED, h.session.state.value.status)
        assertTrue(h.voice.said.last(), h.voice.said.last().startsWith("You have arrived at Dam"))

        h.session.endTrip(); runCurrent()
        assertEquals(GuidanceStatus.IDLE, h.session.state.value.status)
    }

    @Test
    fun offRouteTriggersRerouteAndNewRouteIsUsed() = runTest(UnconfinedTestDispatcher()) {
        // Detour that starts where the driver went (~140 m west) and reaches the same destination
        val detour = route(line(GeoPoint(52.003, 4.898), 0.001, 0.0002, 7) + dest)
        val h = harness(detour)
        h.trip.update { it.copy(phase = TripPhase.ACTIVE) }; runCurrent()

        h.fixes.send(fix(52.002, 4.9)); runCurrent()
        repeat(4) { h.fixes.send(fix(52.003, 4.898)); runCurrent() }

        assertEquals(1, h.routing.requests.size)
        assertEquals(52.003, h.routing.requests.single().latitude, 1e-9)
        assertTrue("Rerouting." in h.voice.said)
        assertEquals(detour, h.trip.state.value.route)

        // The next fix is guided against the new route, and the departure line isn't repeated
        h.fixes.send(fix(52.004, 4.8982)); runCurrent()
        assertEquals(GuidanceStatus.NAVIGATING, h.session.state.value.status)
        assertTrue(h.session.state.value.progress!!.distanceFromRouteM < 10)
        assertEquals(1, h.voice.said.count { it == "Drive north." })
    }

    @Test
    fun waitingAwayFromTheRoadDoesNotHammerTheRoutingServer() = runTest(UnconfinedTestDispatcher()) {
        val h = harness(original)
        h.trip.update { it.copy(phase = TripPhase.ACTIVE) }; runCurrent()
        repeat(60) { h.fixes.send(fix(52.001, 4.8985)); runCurrent() }
        assertEquals(0, h.routing.requests.size)
        assertEquals(GuidanceStatus.NAVIGATING, h.session.state.value.status)
        assertEquals(listOf("Head to the route."), h.voice.said)

        h.fixes.send(fix(52.001, 4.9)); runCurrent() // reaches the road: departure is announced now
        assertEquals("Drive north.", h.voice.said.last())
    }

    @Test
    fun startingAnotherTripWhileNavigatingSwitchesDestinationWithoutGoingIdle() = runTest(UnconfinedTestDispatcher()) {
        val h = harness(original)
        h.trip.update { it.copy(phase = TripPhase.ACTIVE) }; runCurrent()
        assertEquals("Dam", h.session.state.value.destinationName)

        h.trip.update { it.copy(destination = Place("q", "Museum", "", dest), routes = listOf(original.copy(summary = "other"))) }
        runCurrent()
        assertEquals(GuidanceStatus.NAVIGATING, h.session.state.value.status)
        assertEquals("Museum", h.session.state.value.destinationName)
    }

    @Test
    fun startingTheSamePlaceAgainAfterArrivalRestartsGuidance() = runTest(UnconfinedTestDispatcher()) {
        val h = harness(original)
        h.trip.update { it.copy(tripId = 1, phase = TripPhase.ACTIVE) }; runCurrent()
        h.fixes.send(fix(52.0, 4.9)); runCurrent()
        h.fixes.send(fix(52.0099, 4.9)); runCurrent()
        assertEquals(GuidanceStatus.ARRIVED, h.session.state.value.status)

        h.trip.update { it.copy(tripId = 2, routes = listOf(original.copy(summary = "again"))) }; runCurrent()
        assertEquals(GuidanceStatus.NAVIGATING, h.session.state.value.status)
        assertEquals(null, h.session.state.value.progress)
        h.fixes.send(fix(52.0, 4.9)); runCurrent()
        assertEquals(original.distanceM, h.session.state.value.progress!!.remainingDistanceM, 2.0)
    }

    @Test
    fun mutedSessionStaysSilent() = runTest(UnconfinedTestDispatcher()) {
        val h = harness(original)
        h.session.setMuted(true)
        h.trip.update { it.copy(phase = TripPhase.ACTIVE) }; runCurrent()
        h.fixes.send(fix(52.0, 4.9)); runCurrent()
        assertTrue(h.voice.said.isEmpty())
    }
}
