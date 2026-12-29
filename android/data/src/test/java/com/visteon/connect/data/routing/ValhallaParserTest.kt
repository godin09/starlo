package com.visteon.connect.data.routing

import com.visteon.connect.data.Fixtures
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.ManeuverKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uses a real response from the public FOSSGIS Valhalla server (Amsterdam, with 2 alternates). */
class ValhallaParserTest {

    private val routes = ValhallaParser.parseRoutes(Fixtures.read("valhalla_route.json"))

    @Test
    fun parsesPrimaryAndAlternates() {
        assertEquals(3, routes.size)
        assertEquals(6841.0, routes[0].distanceM, 0.5)
        assertEquals(978.686, routes[0].durationS, 0.01)
        assertEquals(5928.0, routes[1].distanceM, 0.5)
    }

    @Test
    fun geometryStartsAndEndsAtRequestedPoints() {
        val g = routes[0].geometry
        assertTrue(g.size > 50)
        assertNear(GeoPoint(52.3791, 4.9003), g.first(), 0.003)
        assertNear(GeoPoint(52.3600, 4.8852), g.last(), 0.003)
    }

    @Test
    fun maneuversAreMappedAndIndexed() {
        routes.forEach { r ->
            val m = r.maneuvers
            assertEquals(ManeuverKind.DEPART, m.first().kind)
            assertEquals(ManeuverKind.ARRIVE, m.last().kind)
            m.forEach {
                assertTrue(it.beginShapeIndex in r.geometry.indices)
                assertTrue(it.endShapeIndex in r.geometry.indices)
                assertTrue(it.instruction.isNotBlank())
            }
            assertTrue(m.zipWithNext().all { (a, b) -> a.beginShapeIndex <= b.beginShapeIndex })
        }
        val kinds = routes[0].maneuvers.map { it.kind }
        assertTrue(ManeuverKind.ROUNDABOUT_ENTER in kinds)
        assertTrue(ManeuverKind.LEFT in kinds)
        assertFalse(ManeuverKind.OTHER in kinds)
    }

    @Test
    fun maneuverLengthsSumToRouteDistance() {
        routes.forEach { r -> assertEquals(r.distanceM, r.maneuvers.sumOf { it.lengthM }, r.distanceM * 0.01) }
    }

    @Test
    fun summaryNamesAMainRoad() {
        assertTrue(routes[0].summary, routes[0].summary.startsWith("via "))
    }

    @Test
    fun errorBodyBecomesFriendlyMessage() {
        assertEquals(
            "No road found near your position or the destination",
            ValhallaParser.parseError(Fixtures.read("valhalla_error.json")),
        )
        assertNull(ValhallaParser.parseError("<html>bad gateway</html>"))
    }

    @Test
    fun requestIncludesHeadingOnlyWhenMoving() {
        val a = GeoPoint(1.0, 2.0)
        val moving = ValhallaRoutingRepository.buildRequest(a, -10f, a, "auto", 2).toString()
        assertTrue(moving, moving.contains("\"heading\":350"))
        val still = ValhallaRoutingRepository.buildRequest(a, null, a, "auto", 0).toString()
        assertFalse(still.contains("heading"))
        assertFalse(still.contains("alternates"))
    }

    private fun assertNear(expected: GeoPoint, actual: GeoPoint, tol: Double) {
        assertEquals(expected.latitude, actual.latitude, tol)
        assertEquals(expected.longitude, actual.longitude, tol)
    }
}
