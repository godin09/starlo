package com.visteon.connect.domain.protocol

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Pi's own tests (ble_schema_test.cpp: 17, ble_state_test.cpp: 14), ported to run against
 * [PiReference]. Passing them shows the Kotlin port behaves like the C++ backend, so the
 * compatibility tests that use it are meaningful.
 */
class PiReferenceTest {

    private fun JsonObject.with(k: String, v: Any?): JsonObject = JsonObject(toMutableMap().apply {
        when (v) {
            null -> remove(k)
            JsonNull -> put(k, JsonNull)
            is Number -> put(k, JsonPrimitive(v))
            is String -> put(k, JsonPrimitive(v))
            is Boolean -> put(k, JsonPrimitive(v))
        }
    })

    private fun valid(type: Int, o: JsonObject) = PiReference.Schema.validate(type, o) == null

    // ---- ble_schema_test.cpp (17) -------------------------------------------------------------
    private val position = buildJsonObject {
        put("version", 1); put("type", "position"); put("sequence", 1); put("latitude", 11.0); put("longitude", 77.0)
        put("heading", 90.0); put("speed_kmh", 25.0); put("accuracy_m", 5.0); put("timestamp_ms", 1800000000000.0)
    }
    private val navigation = buildJsonObject {
        put("version", 1); put("type", "navigation"); put("sequence", 2); put("active", true); put("route_id", "test_route")
        put("maneuver", "turn_right"); put("street", "Test Street"); put("distance_m", 250); put("remaining_m", 5000)
        put("remaining_time_s", 600); put("timestamp_ms", 1800000000000.0)
    }
    private val route = buildJsonObject {
        put("version", 1); put("type", "route"); put("route_id", "test_route"); put("encoding", "polyline6"); put("geometry", "??_ibE_ibE")
    }

    @Test fun s01_validGpsPosition() = assertTrue(valid(1, position))
    @Test fun s02_invalidLatitude() = assertFalse(valid(1, position.with("latitude", 120.0)))
    @Test fun s03_missingLongitude() = assertFalse(valid(1, position.with("longitude", null)))
    @Test fun s04_wrongProtocolVersion() = assertFalse(valid(1, position.with("version", 99)))
    @Test fun s05_negativeSpeed() = assertFalse(valid(1, position.with("speed_kmh", -10)))
    @Test fun s06_unavailableHeading() = assertTrue(valid(1, position.with("heading", JsonNull)))
    @Test fun s07_validNavigation() = assertTrue(valid(2, navigation))
    @Test fun s08_negativeDistance() = assertFalse(valid(2, navigation.with("distance_m", -20)))
    @Test fun s09_missingRouteId() = assertFalse(valid(2, navigation.with("route_id", null)))
    @Test fun s10_navigationInactive() = assertTrue(valid(2, buildJsonObject {
        put("version", 1); put("type", "navigation"); put("sequence", 3); put("active", false); put("timestamp_ms", 1800000000000.0)
    }))
    @Test fun s11_validRouteGeometry() = assertTrue(valid(3, route))
    @Test fun s12_emptyRouteGeometry() = assertFalse(valid(3, route.with("geometry", "")))
    @Test fun s13_truncatedRouteGeometry() = assertFalse(valid(3, route.with("geometry", "??_")))
    @Test fun s14_invalidGeometryCharacter() = assertFalse(valid(3, route.with("geometry", "??!A")))
    @Test fun s15_wrongRouteEncoding() = assertFalse(valid(3, route.with("encoding", "polyline5")))
    @Test fun s16_missingRouteIdentifier() = assertFalse(valid(3, route.with("route_id", null)))
    @Test fun s17_polyline6Accuracy() {
        val d = PiReference.Polyline6.decode("??_ibE_ibE")!!
        assertEquals(2, d.size)
        assertEquals(0.1, d[1].first, 1e-9)
        assertEquals(0.1, d[1].second, 1e-9)
    }

    // ---- ble_state_test.cpp (14) --------------------------------------------------------------
    @Test
    fun stateTests() {
        var clock = 1_800_000_000_000L
        val state = PiReference.NavigationState { clock }
        val codec = PiReference.Codec { clock }
        val now = clock.toDouble()
        var pos = buildJsonObject {
            put("version", 1); put("type", "position"); put("sequence", 1); put("timestamp_ms", now); put("latitude", 0.0); put("longitude", 0.0)
        }
        val packets = PiProtocol.encode(PiProtocol.MessageType.POSITION, 1, pos.toString().toByteArray())
        var accepted = false
        for (i in packets.indices.reversed()) codec.receive("fixture", 1, packets[i]) { t, d -> accepted = state.accept(t, d) }
        // 1
        assertTrue("Fragmented position accepted", accepted && state.snapshot(true).positionValid)
        // 2
        assertFalse("Duplicate sequence rejected", state.accept(1, pos))
        // 3
        pos = pos.with("sequence", 2).with("timestamp_ms", now - 60000)
        assertFalse("Stale timestamp rejected", state.accept(1, pos))
        // 4
        assertFalse("Test data not accepted as navigation", state.accept(1, buildJsonObject { put("test", true) }))
        // 5
        var r = buildJsonObject { put("version", 1); put("type", "route"); put("route_id", "fixture"); put("encoding", "polyline6"); put("geometry", "??AA") }
        assertTrue("Route accepted", state.accept(3, r))
        // 6
        var nav = buildJsonObject {
            put("version", 1); put("type", "navigation"); put("sequence", 1); put("timestamp_ms", now); put("active", true)
            put("route_id", "fixture"); put("maneuver", "turn_right"); put("street", "Test"); put("distance_m", 10)
            put("remaining_m", 20); put("remaining_time_s", 30)
        }
        assertTrue("Matching route ready", state.accept(2, nav) && state.snapshot(true).routeReady)
        // 7
        assertEquals("Route coordinates delivered", 2, state.snapshot(true).routePoints)
        // 8
        assertFalse("Disconnected route hidden", state.snapshot(false).routeReady)
        // 9
        r = r.with("geometry", "??CC")
        assertTrue("Same-ID geometry replacement delivered", state.accept(3, r) && state.snapshot(true).routeReady)
        // 10
        r = r.with("route_id", "fixture-new")
        assertTrue("Mismatched route hidden", state.accept(3, r) && !state.snapshot(true).routeReady)
        // 11
        nav = nav.with("sequence", 2).with("route_id", "fixture-new")
        assertTrue("Reroute becomes available", state.accept(2, nav) && state.snapshot(true).routeId == "fixture-new")
        // 12
        nav = nav.with("sequence", 3).with("active", false)
        assertTrue("Cancellation clears geometry", state.accept(2, nav) && !state.snapshot(true).routeReady)
        // 13
        assertFalse("Disconnected snapshot hides data", state.snapshot(false).positionValid || state.snapshot(false).navigationValid)
        // 14
        state.clear()
        assertFalse("Session reset clears data", state.snapshot(true).routeReady || state.snapshot(true).positionValid)
    }
}
