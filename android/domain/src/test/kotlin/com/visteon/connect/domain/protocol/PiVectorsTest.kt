package com.visteon.connect.domain.protocol

import com.visteon.connect.domain.geo.Geo
import com.visteon.connect.domain.geo.Polyline
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.ManeuverKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Byte-exact compatibility with the Pi package's test_vectors.json, plus encoder edge cases. */
class PiVectorsTest {

    private data class Vector(val name: String, val type: Int, val id: Long, val json: String, val packets: List<ByteArray>)

    private val vectors: List<Vector> = run {
        val text = javaClass.classLoader!!.getResource("pi/test_vectors.json")!!.readText()
        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals(8, root["payload_bytes_per_fragment"]!!.jsonPrimitive.int)
        root["vectors"]!!.jsonArray.map { e ->
            val o = e.jsonObject
            Vector(
                name = o["name"]!!.jsonPrimitive.content,
                type = o["message_type"]!!.jsonPrimitive.int,
                id = o["message_id"]!!.jsonPrimitive.long,
                json = o["json_utf8"]!!.jsonPrimitive.content,
                packets = o["packet_hex"]!!.jsonArray.map { h -> hex(h.jsonPrimitive.content) },
            )
        }
    }

    private fun hex(s: String) = s.split(' ').filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()
    private fun typeOf(code: Int) = PiProtocol.MessageType.entries.first { it.code == code }

    @Test
    fun allFourFixturesArePresent() {
        assertEquals(listOf("position", "navigation", "route", "cancel"), vectors.map { it.name })
    }

    @Test
    fun encoderProducesTheExactFixturePackets() {
        vectors.forEach { v ->
            val packets = PiProtocol.encode(typeOf(v.type), v.id, v.json.toByteArray(Charsets.UTF_8), payloadSize = 8)
            assertEquals("${v.name}: fragment count", v.packets.size, packets.size)
            packets.zip(v.packets).forEachIndexed { i, (ours, theirs) ->
                assertArrayEquals("${v.name}: packet $i", theirs, ours)
            }
        }
    }

    @Test
    fun messageBuildersReproduceTheFixtureJsonExactly() {
        val ts = 1_800_000_000_000L
        val fix = LocationFix(11.0168, 76.9558, accuracyM = 5f, speedMps = null, bearingDeg = 90f, altitudeM = null, provider = "gps", timeEpochMs = ts, elapsedRealtimeMs = 0)
        val byName = vectors.associateBy { it.name }
        assertEquals(byName.getValue("position").json, PiProtocol.position(1, ts, fix))
        assertEquals(
            byName.getValue("navigation").json,
            PiProtocol.navigationActive(1, ts, "fixture", "turn_right", "Test street", 100.0, 1200.0, 180.0),
        )
        assertEquals(byName.getValue("route").json, PiProtocol.route("fixture", "??AA"))
        assertEquals(byName.getValue("cancel").json, PiProtocol.navigationInactive(2, ts))
        // And "??AA" is exactly what our Polyline6 encoder makes for the fixture's two points
        assertEquals("??AA", Polyline.encode(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.000001, 0.000001)), 6))
    }

    @Test
    fun piDecoderAcceptsEveryFixtureEvenOutOfOrder() {
        val clock = 1_800_000_000_000L
        vectors.forEach { v ->
            val codec = PiReference.Codec { clock }
            var got: JsonObject? = null
            v.packets.reversed().forEach { p -> codec.receive("phone", v.type, p) { _, o -> got = o } }
            assertNotNull(v.name, got)
            assertNull("${v.name}: ${PiReference.Schema.validate(v.type, got!!)}", PiReference.Schema.validate(v.type, got!!))
        }
    }

    @Test
    fun payloadSizeFollowsMtu() {
        assertEquals(8, PiProtocol.payloadSizeForMtu(23))
        assertEquals(232, PiProtocol.payloadSizeForMtu(247))
        assertEquals(500, PiProtocol.payloadSizeForMtu(517)) // capped at 512-byte packets
        assertEquals(8, PiProtocol.payloadSizeForMtu(10)) // never below the default
    }

    @Test
    fun everyPacketFitsOneAttWriteAndThePiReassemblesIt() {
        val json = PiProtocol.route("r1", Polyline.encode((0..3000).map { GeoPoint(11.0 + it * 1e-4, 76.9 + it * 1e-4) }, 6))
        for (mtu in listOf(23, 185, 247, 517)) {
            val packets = PiProtocol.encode(PiProtocol.MessageType.ROUTE, 0xFFFF_FFFFL, json.toByteArray(), PiProtocol.payloadSizeForMtu(mtu))
            assertTrue(packets.all { it.size <= minOf(512, mtu - 3) && it.size > 12 })
            val codec = PiReference.Codec()
            var got: JsonObject? = null
            packets.shuffled(java.util.Random(mtu.toLong())).forEach { p -> codec.receive("phone", 3, p) { _, o -> got = o } }
            assertEquals("mtu $mtu", json, got.toString())
        }
    }

    @Test
    fun messageIdIsUint32LittleEndian() {
        val p = PiProtocol.encode(PiProtocol.MessageType.POSITION, 0x1_0203_0405L, "{}".toByteArray()).single()
        assertArrayEquals(byteArrayOf(1, 1, 5, 4, 3, 2, 0, 0, 1, 0, 2, 0), p.copyOfRange(0, 12)) // wraps modulo 2^32
    }

    @Test
    fun multiByteUtf8IsSplitByBytesNotCharacters() {
        val json = PiProtocol.navigationActive(1, 1_800_000_000_000L, "r", "turn_left", "Straße – Café", 1.0, 2.0, 3.0)
        val packets = PiProtocol.encode(PiProtocol.MessageType.NAVIGATION, 7, json.toByteArray(), 8)
        val codec = PiReference.Codec { 1_800_000_000_000L }
        var got: JsonObject? = null
        packets.forEach { codec.receive("phone", 2, it) { _, o -> got = o } }
        assertEquals("Straße – Café", got!!["street"]!!.jsonPrimitive.content)
    }

    @Test
    fun positionOmitsUnknownMeasurementsAndNormalizesHeading() {
        val noHeading = LocationFix(1.0, 2.0, null, null, null, null, "gps", 0, 0)
        val json = PiProtocol.position(5, 1_800_000_000_000L, noHeading)
        assertFalse(json.contains("heading") || json.contains("speed_kmh") || json.contains("accuracy_m"))
        val o = PiReference.parse(PiProtocol.position(6, 1_800_000_000_000L, noHeading.copy(bearingDeg = -10f, speedMps = 10f, accuracyM = 3.25f)))
        assertEquals(350.0, o["heading"]!!.jsonPrimitive.content.toDouble(), 1e-9)
        assertEquals(36.0, o["speed_kmh"]!!.jsonPrimitive.content.toDouble(), 1e-9)
        assertNull(PiReference.Schema.validate(1, o))
    }

    @Test
    fun longTextIsTruncatedSafely() {
        val longStreet = "A".repeat(600)
        val emoji = "x".repeat(63) + "🚗" // surrogate pair straddles the 64-unit limit
        val o = PiReference.parse(PiProtocol.navigationActive(1, 1, "r", emoji, longStreet, 0.0, 0.0, 0.0))
        assertEquals(512, o["street"]!!.jsonPrimitive.content.length)
        assertEquals(63, o["maneuver"]!!.jsonPrimitive.content.length)
    }

    @Test
    fun maneuverNamesUseArrowsOnlyForRealEquivalents() {
        assertEquals("turn_left", PiProtocol.maneuver(ManeuverKind.SHARP_LEFT))
        assertEquals("turn_right", PiProtocol.maneuver(ManeuverKind.SLIGHT_RIGHT))
        assertEquals("uturn", PiProtocol.maneuver(ManeuverKind.U_TURN_RIGHT))
        assertEquals("roundabout", PiProtocol.maneuver(ManeuverKind.ROUNDABOUT_ENTER))
        assertEquals("straight", PiProtocol.maneuver(ManeuverKind.KEEP_STRAIGHT))
        assertEquals("keep_left", PiProtocol.maneuver(ManeuverKind.KEEP_LEFT)) // shown as "unavailable", not a turn arrow
        ManeuverKind.entries.forEach { k -> val m = PiProtocol.maneuver(k); assertTrue(m.isNotEmpty() && m.length <= 64) }
    }

    @Test
    fun oversizedRoutesAreSimplifiedNotTruncated() {
        // ~60k points: over the 32768-point and 65536-character limits
        val pts = (0 until 60_000).map { i -> GeoPoint(11.0 + i * 2e-5, 76.9 + Math.sin(i / 50.0) * 1e-3) }
        val g = PiProtocol.fitRouteGeometry("big", pts)!!
        val decoded = PiReference.Polyline6.decode(g)!!
        assertTrue(decoded.size in 2..32_768)
        assertTrue(g.length <= 65_536)
        assertNull(PiReference.Schema.validate(3, PiReference.parse(PiProtocol.route("big", g))))
        // Ends preserved exactly; shape within metres
        assertEquals(pts.first().latitude, decoded.first().first, 1e-6)
        assertEquals(pts.last().longitude, decoded.last().second, 1e-6)
        assertTrue(Geo.distanceM(pts.last(), GeoPoint(decoded.last().first, decoded.last().second)) < 1.0)
    }

    @Test
    fun smallRoutesAreSentUnchanged() {
        val pts = listOf(GeoPoint(11.0168, 76.9558), GeoPoint(11.02, 76.95), GeoPoint(11.0236, 76.9036))
        assertEquals(Polyline.encode(pts, 6), PiProtocol.fitRouteGeometry("r", pts))
        assertNull(PiProtocol.fitRouteGeometry("r", pts.take(1)))
    }
}
