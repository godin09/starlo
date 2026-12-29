package com.visteon.connect.domain.guidance

import com.visteon.connect.domain.geo.Geo
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.Maneuver
import com.visteon.connect.domain.model.ManeuverKind
import com.visteon.connect.domain.model.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic L-shaped route: 10 steps north (~1112 m), right turn, 10 steps east (~685 m).
 */
internal object TestRoute {
    val north = (0..10).map { GeoPoint(52.0 + it * 0.001, 4.9) }
    val east = (1..10).map { GeoPoint(52.01, 4.9 + it * 0.001) }
    val geometry = north + east
    val leg1 = Geo.distanceM(north.first(), north.last())
    val leg2 = Geo.distanceM(north.last(), east.last())

    fun m(kind: ManeuverKind, text: String, begin: Int, end: Int, len: Double, dur: Double, alert: String? = null, pre: String? = null) =
        Maneuver(kind, text, alert, pre, null, listOf("Street"), len, dur, begin, end)

    val route = Route(
        geometry = geometry,
        distanceM = leg1 + leg2,
        durationS = 160.0,
        maneuvers = listOf(
            m(ManeuverKind.DEPART, "Drive north on Noordweg.", 0, 10, leg1, 100.0, pre = "Drive north on Noordweg."),
            m(ManeuverKind.RIGHT, "Turn right onto Oostlaan.", 10, 20, leg2, 60.0, alert = "Turn right onto Oostlaan.", pre = "Turn right onto Oostlaan."),
            m(ManeuverKind.ARRIVE, "You have arrived at your destination.", 20, 20, 0.0, 0.0, alert = "Your destination is on the left."),
        ),
        summary = "via Noordweg",
    )
    val destination = geometry.last()

    var clock = 0L
    fun fix(lat: Double, lon: Double, speed: Float? = 10f, bearing: Float? = null, accuracy: Float = 5f): LocationFix {
        clock += 1_000
        return LocationFix(lat, lon, accuracy, speed, bearing, null, "gps", clock, clock)
    }
}

class GuidanceEngineTest {
    private val r = TestRoute
    private fun engine() = GuidanceEngine(r.route, r.destination)

    @Test
    fun progressAtStart() {
        val u = engine().update(r.fix(52.0, 4.9))
        val p = u.progress
        assertEquals(1, p.upcomingIndex)
        assertEquals(ManeuverKind.RIGHT, p.upcoming.kind)
        assertEquals(r.leg1, p.distanceToUpcomingM, 1.0)
        assertEquals(r.leg1 + r.leg2, p.remainingDistanceM, 1.0)
        assertEquals(160.0, p.remainingDurationS, 0.5)
        assertFalse(u.offRoute)
        assertFalse(u.arrived)
    }

    @Test
    fun snapsSlightlyOffsetFixHalfwayUpFirstLeg() {
        // ~10 m east of the road, halfway up the first leg
        val p = engine().update(r.fix(52.005, 4.90015)).progress
        assertEquals(10.0, p.distanceFromRouteM, 1.5)
        assertEquals(r.leg1 / 2, p.distanceAlongM, 2.0)
        assertEquals(4.9, p.snappedPoint.longitude, 1e-9)
        assertEquals(0.0, p.routeBearingDeg, 0.5) // heading north
        assertEquals(50.0 + 60.0, p.remainingDurationS, 0.5)
    }

    @Test
    fun afterTheTurnArrivalIsNext() {
        val e = engine()
        e.update(r.fix(52.009, 4.9))
        val p = e.update(r.fix(52.01, 4.905)).progress
        assertEquals(2, p.upcomingIndex)
        assertEquals(ManeuverKind.ARRIVE, p.upcoming.kind)
        assertNull(p.following)
        assertEquals(r.leg2 / 2, p.remainingDistanceM, 2.0)
        assertEquals(30.0, p.remainingDurationS, 0.5)
        assertEquals(90.0, p.routeBearingDeg, 0.5) // heading east
    }

    @Test
    fun singleGpsJumpIsNotOffRoute() {
        val e = engine()
        e.update(r.fix(52.002, 4.9))
        assertFalse(e.update(r.fix(52.003, 4.8985)).offRoute) // ~100 m west, once
        assertFalse(e.update(r.fix(52.004, 4.9)).offRoute)
        assertFalse(e.update(r.fix(52.005, 4.8985)).offRoute)
    }

    @Test
    fun sustainedDeviationIsOffRouteAndRecovers() {
        val e = engine()
        e.update(r.fix(52.002, 4.9))
        val results = (1..4).map { e.update(r.fix(52.003, 4.8985)).offRoute }
        // 3+ off-route fixes spanning >= 3 s: at 1 Hz that is the 4th fix (t = 0, 1, 2, 3 s)
        assertEquals(listOf(false, false, false, true), results)
        // Progress is held at the last on-route position while off-route
        assertEquals(r.leg1 * 0.2, e.update(r.fix(52.003, 4.8985)).progress.distanceAlongM, 2.0)
        assertFalse(e.update(r.fix(52.004, 4.9)).offRoute)
    }

    @Test
    fun startingAwayFromTheRoadNeverReroutesWhileWaiting() {
        val e = engine()
        // ~100 m west of the start, parked for a minute with a little GPS jitter
        repeat(60) { i ->
            val u = e.update(r.fix(52.001 + (i % 3) * 0.0001, 4.8985, speed = 0f))
            assertFalse("t=$i", u.offRoute)
            assertTrue(u.progress.joining)
        }
        // Reaching the road starts normal guidance; leaving it afterwards reroutes as before
        assertFalse(e.update(r.fix(52.001, 4.9)).progress.joining)
        assertEquals(listOf(false, false, false, true), (1..4).map { e.update(r.fix(52.002, 4.8985)).offRoute })
    }

    @Test
    fun drivingAwayWithoutEverJoiningStillReroutes() {
        val e = engine()
        // Starts 100 m west and drives further west, ~34 m per fix
        val flags = (0..9).map { e.update(r.fix(52.001, 4.8985 - it * 0.0005)).offRoute }
        assertFalse(flags[3]) // ~103 m travelled: not yet
        assertTrue(flags[5]) // ~171 m travelled
    }

    @Test
    fun poorAccuracyWidensTheCorridor() {
        val e = engine()
        // 60 m off, but accuracy is 50 m: corridor = 30 + 50 = 80 m
        repeat(5) { assertFalse(e.update(r.fix(52.003, 4.89912, accuracy = 50f)).offRoute) }
    }

    @Test
    fun drivingTheWrongWayTriggersReroute() {
        val e = engine()
        val flags = (0 until 5).map { e.update(r.fix(52.008 - it * 0.0005, 4.9, speed = 12f, bearing = 180f)).offRoute }
        assertEquals(listOf(false, false, false, false, true), flags)
    }

    @Test
    fun arrivalNearTheEnd() {
        val e = engine()
        e.update(r.fix(52.01, 4.905))
        val u = e.update(r.fix(52.01, 4.9098))
        assertTrue(u.arrived)
        assertFalse(u.offRoute)
    }

    @Test
    fun remainingGeometryStartsAtVehicle() {
        val e = engine()
        val p = e.update(r.fix(52.0055, 4.9)).progress
        val rem = e.remainingGeometry(p)
        assertEquals(p.snappedPoint, rem.first())
        assertEquals(r.destination, rem.last())
        assertEquals(r.geometry.size - p.segmentIndex, rem.size)
    }

    @Test
    fun angleDiffWraps() {
        assertEquals(20.0, GuidanceEngine.angleDiff(350.0, 10.0), 1e-9)
        assertEquals(180.0, GuidanceEngine.angleDiff(0.0, 180.0), 1e-9)
    }
}

class AnnouncementPlannerTest {
    private val r = TestRoute

    private fun progressAt(lat: Double, lon: Double, e: GuidanceEngine) = e.update(r.fix(lat, lon)).progress

    @Test
    fun departThenEarlyThenNowEachOnce() {
        val e = GuidanceEngine(r.route, r.destination)
        val p = AnnouncementPlanner(DistanceUnit.METRIC)
        val said = mutableListOf<String?>()
        said += p.next(r.route, progressAt(52.0, 4.9, e), 10f) // depart
        said += p.next(r.route, progressAt(52.002, 4.9, e), 10f) // ~890 m to turn: too early at 36 km/h
        said += p.next(r.route, progressAt(52.0066, 4.9, e), 10f) // ~380 m: early prompt
        said += p.next(r.route, progressAt(52.0067, 4.9, e), 10f) // repeat suppressed
        said += p.next(r.route, progressAt(52.0095, 4.9, e), 10f) // ~55 m: final prompt
        said += p.next(r.route, progressAt(52.0096, 4.9, e), 10f) // repeat suppressed
        assertEquals(
            listOf(
                "Drive north on Noordweg.",
                null,
                "In 400 meters, turn right onto Oostlaan.",
                null,
                "Turn right onto Oostlaan.",
                null,
            ),
            said,
        )
    }

    @Test
    fun arrivalIsAnnouncedOnce() {
        val p = AnnouncementPlanner(DistanceUnit.METRIC)
        assertEquals("You have arrived at Dam Square.", p.arrival("Dam Square"))
        assertNull(p.arrival("Dam Square"))
    }

    @Test
    fun rerouteDoesNotRepeatDeparture() {
        val e = GuidanceEngine(r.route, r.destination)
        val p = AnnouncementPlanner(DistanceUnit.METRIC)
        p.next(r.route, progressAt(52.0, 4.9, e), 10f)
        p.onNewRoute(rerouted = true)
        assertNull(p.next(r.route, progressAt(52.001, 4.9, e), 10f))
    }

    @Test
    fun spokenDistances() {
        assertEquals("50 meters", SpokenDistance.phrase(30.0, DistanceUnit.METRIC))
        assertEquals("250 meters", SpokenDistance.phrase(240.0, DistanceUnit.METRIC))
        assertEquals("800 meters", SpokenDistance.phrase(780.0, DistanceUnit.METRIC))
        assertEquals("1 kilometer", SpokenDistance.phrase(1_020.0, DistanceUnit.METRIC))
        assertEquals("1.5 kilometers", SpokenDistance.phrase(1_480.0, DistanceUnit.METRIC))
        assertEquals("200 feet", SpokenDistance.phrase(60.0, DistanceUnit.IMPERIAL))
        assertEquals("half a mile", SpokenDistance.phrase(800.0, DistanceUnit.IMPERIAL))
        assertEquals("2 miles", SpokenDistance.phrase(3_300.0, DistanceUnit.IMPERIAL))
    }
}
