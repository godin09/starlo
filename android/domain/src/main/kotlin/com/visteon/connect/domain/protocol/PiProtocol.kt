package com.visteon.connect.domain.protocol

import com.visteon.connect.domain.geo.Polyline
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.ManeuverKind
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Raspberry Pi cluster BLE protocol v1, as implemented by the Pi's C++ backend
 * (ble_packet_encoder.h, ble_packet_codec.h, ble_json_schema.h, ble_navigation_state.h).
 * See BLE_PROTOCOL.md. This file must not invent fields: it mirrors the Pi exactly.
 */
object PiProtocol {
    const val VERSION = 1
    const val HEADER_SIZE = 12

    /** Payload per fragment at the default ATT MTU of 23 (20-byte write). */
    const val DEFAULT_PAYLOAD = 8

    /** The Pi rejects packets larger than this (header + payload). */
    const val MAX_PACKET = 512
    const val MAX_JSON_BYTES = 65_536
    const val MAX_FRAGMENTS = 8_192
    const val MAX_ROUTE_POINTS = 32_768
    const val MAX_GEOMETRY_CHARS = 65_536
    const val MAX_ROUTE_ID = 128
    const val MAX_MANEUVER = 64
    const val MAX_STREET = 512

    /** The Pi marks position/navigation stale after this; we must refresh well before it. */
    const val FRESHNESS_MS = 5_000L

    /** Largest exact integer in a JSON double; the Pi's limit for sequence and timestamp. */
    const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

    enum class MessageType(val code: Int) { POSITION(1), NAVIGATION(2), ROUTE(3) }

    /**
     * Payload bytes per fragment for a negotiated ATT MTU:
     * min(512, mtu - 3) - 12, i.e. 8 at the default MTU of 23 and 232 at 247.
     * Each GATT write is header + payload and never exceeds one ATT packet,
     * because the Pi ignores long (offset) writes.
     */
    fun payloadSizeForMtu(mtu: Int): Int = (minOf(MAX_PACKET, mtu - 3) - HEADER_SIZE).coerceAtLeast(DEFAULT_PAYLOAD)

    /**
     * Splits UTF-8 JSON bytes into packets with the 12-byte header:
     * version u8 | type u8 | message_id u32 | fragment_index u16 | fragment_count u16 | payload_length u16,
     * all little-endian, followed by a non-empty payload slice. Port of encodeBleMessage().
     */
    fun encode(type: MessageType, messageId: Long, json: ByteArray, payloadSize: Int = DEFAULT_PAYLOAD): List<ByteArray> {
        require(json.isNotEmpty() && json.size <= MAX_JSON_BYTES) { "JSON must be 1..$MAX_JSON_BYTES bytes, was ${json.size}" }
        require(payloadSize in 1..(MAX_PACKET - HEADER_SIZE)) { "payload size $payloadSize out of range" }
        val count = (json.size + payloadSize - 1) / payloadSize
        require(count <= MAX_FRAGMENTS) { "$count fragments exceeds $MAX_FRAGMENTS" }
        val id = messageId and 0xFFFF_FFFFL
        return (0 until count).map { index ->
            val start = index * payloadSize
            val len = minOf(payloadSize, json.size - start)
            ByteArray(HEADER_SIZE + len).also { p ->
                p[0] = VERSION.toByte()
                p[1] = type.code.toByte()
                putU32(p, 2, id)
                putU16(p, 6, index)
                putU16(p, 8, count)
                putU16(p, 10, len)
                System.arraycopy(json, start, p, HEADER_SIZE, len)
            }
        }
    }

    private fun putU32(b: ByteArray, at: Int, v: Long) {
        for (i in 0 until 4) b[at + i] = (v ushr (8 * i)).toByte()
    }

    private fun putU16(b: ByteArray, at: Int, v: Int) {
        b[at] = v.toByte()
        b[at + 1] = (v ushr 8).toByte()
    }

    // ---- JSON messages ------------------------------------------------------------------
    // Key order follows the Pi's documentation and fixtures; whole numbers are written as integers.

    fun position(sequence: Long, timestampMs: Long, fix: LocationFix): String = buildJsonObject {
        put("version", VERSION)
        put("type", "position")
        put("sequence", sequence)
        put("timestamp_ms", timestampMs)
        put("latitude", number(fix.latitude))
        put("longitude", number(fix.longitude))
        // Optional measurements are omitted when unknown: never 0 as "unknown heading".
        fix.bearingDeg?.takeIf { it.isFinite() }?.let { put("heading", number(normalizeHeading(it.toDouble()))) }
        fix.speedMps?.takeIf { it.isFinite() && it >= 0f }?.let { put("speed_kmh", number(round1((it * 3.6).coerceAtMost(1000.0)))) }
        fix.accuracyM?.takeIf { it.isFinite() && it >= 0f }?.let { put("accuracy_m", number(round1(it.toDouble().coerceAtMost(100_000.0)))) }
    }.toString()

    fun navigationActive(
        sequence: Long,
        timestampMs: Long,
        routeId: String,
        maneuver: String,
        street: String,
        distanceM: Double,
        remainingM: Double,
        remainingTimeS: Double,
    ): String = buildJsonObject {
        put("version", VERSION)
        put("type", "navigation")
        put("sequence", sequence)
        put("timestamp_ms", timestampMs)
        put("active", true)
        put("route_id", routeId)
        put("maneuver", truncateUtf16(maneuver, MAX_MANEUVER))
        put("street", truncateUtf16(street, MAX_STREET))
        put("distance_m", number(distanceM.coerceIn(0.0, 1e8).roundToLong().toDouble()))
        put("remaining_m", number(remainingM.coerceIn(0.0, 1e8).roundToLong().toDouble()))
        put("remaining_time_s", number(remainingTimeS.coerceIn(0.0, 1e8).roundToLong().toDouble()))
    }.toString()

    /** Cancellation: inactive navigation, route and guidance fields omitted. */
    fun navigationInactive(sequence: Long, timestampMs: Long): String = buildJsonObject {
        put("version", VERSION)
        put("type", "navigation")
        put("sequence", sequence)
        put("timestamp_ms", timestampMs)
        put("active", false)
    }.toString()

    fun route(routeId: String, geometry: String): String = buildJsonObject {
        put("version", VERSION)
        put("type", "route")
        put("route_id", routeId)
        put("encoding", "polyline6")
        put("geometry", geometry)
    }.toString()

    /**
     * Encodes route geometry within the Pi's limits (2..32768 points, ≤65536 encoded characters,
     * whole JSON ≤65536 bytes). Never truncates: if too large, the line is simplified
     * (Douglas–Peucker) with increasing tolerance and re-checked. Returns null if it can't fit.
     */
    fun fitRouteGeometry(routeId: String, points: List<GeoPoint>): String? {
        if (points.size < 2) return null
        var tolerance = 0.0
        var current = points
        repeat(12) {
            if (current.size in 2..MAX_ROUTE_POINTS) {
                val encoded = Polyline.encode(current, precision = 6)
                if (encoded.length <= MAX_GEOMETRY_CHARS &&
                    route(routeId, encoded).toByteArray(Charsets.UTF_8).size <= MAX_JSON_BYTES
                ) return encoded
            }
            tolerance = if (tolerance == 0.0) 1.0 else tolerance * 2 // metres
            current = Simplify.douglasPeucker(points, tolerance)
        }
        return null
    }

    /**
     * App maneuver → Pi maneuver string. The Pi UI draws arrows for turn_left/left, turn_right/right,
     * straight/continue, uturn/u_turn and roundabout. Any other non-empty string is accepted and shown
     * as "unavailable" instead of a misleading arrow, so only real equivalents map to arrow names.
     */
    fun maneuver(kind: ManeuverKind): String = when (kind) {
        ManeuverKind.LEFT, ManeuverKind.SHARP_LEFT, ManeuverKind.SLIGHT_LEFT -> "turn_left"
        ManeuverKind.RIGHT, ManeuverKind.SHARP_RIGHT, ManeuverKind.SLIGHT_RIGHT -> "turn_right"
        ManeuverKind.STRAIGHT, ManeuverKind.KEEP_STRAIGHT, ManeuverKind.RAMP_STRAIGHT -> "straight"
        ManeuverKind.CONTINUE, ManeuverKind.DEPART -> "continue"
        ManeuverKind.U_TURN_LEFT, ManeuverKind.U_TURN_RIGHT -> "uturn"
        ManeuverKind.ROUNDABOUT_ENTER, ManeuverKind.ROUNDABOUT_EXIT -> "roundabout"
        ManeuverKind.ARRIVE -> "arrive"
        ManeuverKind.RAMP_LEFT -> "ramp_left"
        ManeuverKind.RAMP_RIGHT -> "ramp_right"
        ManeuverKind.EXIT_LEFT -> "exit_left"
        ManeuverKind.EXIT_RIGHT -> "exit_right"
        ManeuverKind.KEEP_LEFT -> "keep_left"
        ManeuverKind.KEEP_RIGHT -> "keep_right"
        ManeuverKind.MERGE, ManeuverKind.MERGE_LEFT, ManeuverKind.MERGE_RIGHT -> "merge"
        ManeuverKind.FERRY_ENTER, ManeuverKind.FERRY_EXIT -> "ferry"
        ManeuverKind.OTHER -> "other"
    }

    /** Whole numbers as JSON integers (matches the Pi fixtures), others as decimals. */
    private fun number(v: Double): JsonPrimitive =
        if (v.isFinite() && v == Math.rint(v) && abs(v) < 1e15) JsonPrimitive(v.toLong()) else JsonPrimitive(v)

    private fun normalizeHeading(deg: Double): Double {
        val r = round1(((deg % 360.0) + 360.0) % 360.0)
        return if (r >= 360.0) 0.0 else r
    }

    private fun round1(v: Double) = Math.round(v * 10.0) / 10.0

    /** Truncates to at most [max] UTF-16 code units without splitting a surrogate pair (the Pi counts QString units). */
    fun truncateUtf16(s: String, max: Int): String {
        if (s.length <= max) return s
        var end = max
        if (Character.isHighSurrogate(s[end - 1])) end--
        return s.substring(0, end)
    }
}

/** Route simplification used only when a route exceeds the Pi's geometry limits. */
object Simplify {
    /** Iterative Douglas–Peucker with a tolerance in metres; keeps first and last points. */
    fun douglasPeucker(points: List<GeoPoint>, toleranceM: Double): List<GeoPoint> {
        if (points.size <= 2) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true
        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, points.lastIndex))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast().let { it[0] to it[1] }
            var maxD = -1.0
            var idx = -1
            for (i in a + 1 until b) {
                val d = perpendicularM(points[i], points[a], points[b])
                if (d > maxD) {
                    maxD = d
                    idx = i
                }
            }
            if (idx != -1 && maxD > toleranceM) {
                keep[idx] = true
                stack.addLast(intArrayOf(a, idx))
                stack.addLast(intArrayOf(idx, b))
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    private fun perpendicularM(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val k = 111_195.0
        val kx = k * Math.cos(Math.toRadians(p.latitude))
        val ax = (a.longitude - p.longitude) * kx
        val ay = (a.latitude - p.latitude) * k
        val bx = (b.longitude - p.longitude) * kx
        val by = (b.latitude - p.latitude) * k
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
        val x = ax + t * dx
        val y = ay + t * dy
        return Math.sqrt(x * x + y * y)
    }
}
