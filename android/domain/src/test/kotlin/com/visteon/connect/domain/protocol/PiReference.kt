package com.visteon.connect.domain.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.math.floor

/**
 * Test-only Kotlin port of the Raspberry Pi's C++ receive path, line for line:
 *   ble_packet_codec.h      → [Codec]
 *   ble_json_schema.h       → [Schema]
 *   polyline6_decoder.h     → [Polyline6]
 *   ble_navigation_state.h  → [NavigationState]
 * Used to check that what the app sends would be accepted by the Pi. Its fidelity is checked by
 * [PiReferenceTest], which ports the Pi's own 17 schema and 14 state tests.
 */
object PiReference {

    // ---- ble_packet_codec.h ----------------------------------------------------------------
    class Codec(private val nowMs: () -> Long = System::currentTimeMillis) {
        private class Assembly(val count: Int, val startedMs: Long) {
            var size = 0
            val fragments = sortedMapOf<Int, ByteArray>()
        }

        private val pending = LinkedHashMap<String, Assembly>()
        val warnings = mutableListOf<String>()

        fun receive(peer: String, expectedType: Int, packet: ByteArray, onMessage: (Int, JsonObject) -> Unit) {
            pending.entries.removeIf { nowMs() - it.value.startedMs >= 60_000 }
            if (peer.isEmpty() || packet.size < 12 || packet.size > 512) {
                warnings += "Invalid packet size or peer"; return
            }
            val version = u8(packet, 0)
            val type = u8(packet, 1)
            val id = u32(packet, 2)
            val index = u16(packet, 6)
            val count = u16(packet, 8)
            val length = u16(packet, 10)
            if (version != 1 || type != expectedType || count == 0 || count > 8192 || index >= count ||
                length == 0 || length != packet.size - 12
            ) {
                warnings += "Invalid packet header"; return
            }
            val key = "$peer:$type:$id"
            if (key !in pending) {
                if (pending.size >= 8) {
                    warnings += "Assembly limit reached"; return
                }
                pending[key] = Assembly(count, nowMs())
            }
            val a = pending.getValue(key)
            if (a.count != count) {
                pending.remove(key); return
            }
            val payload = packet.copyOfRange(12, packet.size)
            a.fragments[index]?.let { existing ->
                if (!existing.contentEquals(payload)) pending.remove(key)
                return
            }
            if (a.size + payload.size > 65_536) {
                pending.remove(key); warnings += "Message too large"; return
            }
            a.fragments[index] = payload
            a.size += payload.size
            if (a.fragments.size != count) return
            val complete = (0 until count).fold(ByteArray(0)) { acc, i -> acc + a.fragments.getValue(i) }
            pending.remove(key)
            val obj = runCatching { Json.parseToJsonElement(complete.toString(Charsets.UTF_8)) as JsonObject }.getOrNull()
            if (obj == null) {
                warnings += "Invalid JSON"; return
            }
            onMessage(type, obj)
        }

        val pendingCount get() = pending.size

        private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
        private fun u16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
        private fun u32(b: ByteArray, i: Int) = (u16(b, i).toLong()) or (u16(b, i + 2).toLong() shl 16)
    }

    // ---- polyline6_decoder.h ---------------------------------------------------------------
    object Polyline6 {
        fun decode(encoded: String): List<Pair<Double, Double>>? {
            if (encoded.isEmpty() || encoded.length > 65_536) return null
            var index = 0
            var lat = 0L
            var lon = 0L
            val out = ArrayList<Pair<Double, Double>>()
            fun readDelta(): Long? {
                var result = 0L
                var shift = 0
                while (shift <= 25) {
                    if (index >= encoded.length) return null
                    val c = encoded[index++].code - 63
                    if (c < 0 || c > 63) return null
                    result = result or ((c and 31).toLong() shl shift)
                    if (c and 32 == 0) return if (result and 1L != 0L) -((result ushr 1) + 1) else (result ushr 1)
                    shift += 5
                }
                return null
            }
            while (index < encoded.length) {
                val dLat = readDelta() ?: return null
                val dLon = readDelta() ?: return null
                lat += dLat
                lon += dLon
                if (lat < -90_000_000 || lat > 90_000_000 || lon < -180_000_000 || lon > 180_000_000) return null
                out += lat / 1_000_000.0 to lon / 1_000_000.0
                if (out.size > 32_768) return null
            }
            return if (out.size < 2) null else out
        }
    }

    // ---- ble_json_schema.h ------------------------------------------------------------------
    object Schema {
        private fun JsonObject.v(k: String): JsonElement? = this[k]
        private fun JsonElement?.isDouble() = this is JsonPrimitive && !isString && doubleOrNull != null
        private fun JsonElement?.toDouble() = if (isDouble()) (this as JsonPrimitive).doubleOrNull!! else 0.0
        private fun JsonElement?.str() = if (this is JsonPrimitive && isString) content else ""
        private fun JsonElement?.isString() = this is JsonPrimitive && isString
        private fun JsonElement?.isBool() = this is JsonPrimitive && !isString && booleanOrNull != null

        private fun numberInRange(v: JsonElement?, min: Double, max: Double): Boolean {
            if (!v.isDouble()) return false
            val n = v.toDouble()
            return n.isFinite() && n >= min && n <= max
        }

        private fun unsignedInteger(v: JsonElement?, max: Double) = numberInRange(v, 0.0, max) && floor(v.toDouble()) == v.toDouble()

        private fun optionalNumber(o: JsonObject, k: String, min: Double, max: Double): Boolean {
            val v = o.v(k)
            return v == null || v is JsonNull || numberInRange(v, min, max)
        }

        /** Returns null when valid, otherwise the Pi's rejection reason. */
        fun validate(type: Int, data: JsonObject): String? {
            if (type == 3) {
                if (data.v("version").toDouble() != 1.0 || data.v("type").str() != "route" || data.v("encoding").str() != "polyline6") {
                    return "Invalid route format"
                }
                val routeId = data.v("route_id").str()
                if (routeId.isEmpty() || routeId.length > 128) return "Invalid route ID"
                if (Polyline6.decode(data.v("geometry").str()) == null) return "Invalid route geometry"
                return null
            }
            if (!data.v("version").isDouble() || data.v("version").toDouble() != 1.0) return "Unsupported protocol version"
            if (!unsignedInteger(data.v("sequence"), 9007199254740991.0)) return "Invalid sequence number"
            if (!unsignedInteger(data.v("timestamp_ms"), 9007199254740991.0) || data.v("timestamp_ms").toDouble() == 0.0) {
                return "Invalid timestamp"
            }
            if (type == 1) {
                if (data.v("type").str() != "position") return "Incorrect position message type"
                if (!numberInRange(data.v("latitude"), -90.0, 90.0) || !numberInRange(data.v("longitude"), -180.0, 180.0)) {
                    return "Invalid GPS coordinates"
                }
                if (!optionalNumber(data, "heading", 0.0, 360.0) || !optionalNumber(data, "speed_kmh", 0.0, 1000.0) ||
                    !optionalNumber(data, "accuracy_m", 0.0, 100000.0)
                ) return "Invalid GPS measurement"
                return null
            }
            if (type == 2) {
                if (data.v("type").str() != "navigation" || !data.v("active").isBool()) return "Invalid navigation message"
                if ((data.v("active") as JsonPrimitive).booleanOrNull == false) return null
                if (!data.v("route_id").isString() || data.v("route_id").str().isEmpty()) return "Missing route ID"
                if (!data.v("maneuver").isString() || data.v("maneuver").str().isEmpty() || !data.v("street").isString()) {
                    return "Invalid maneuver or street"
                }
                if (!numberInRange(data.v("distance_m"), 0.0, 1e8) || !numberInRange(data.v("remaining_m"), 0.0, 1e8) ||
                    !numberInRange(data.v("remaining_time_s"), 0.0, 1e8)
                ) return "Invalid navigation distance or ETA"
                return null
            }
            return "Unsupported message type"
        }
    }

    // ---- ble_navigation_state.h -------------------------------------------------------------
    class NavigationState(private val nowMs: () -> Long = System::currentTimeMillis) {
        private var position: JsonObject? = null
        private var navigation: JsonObject? = null
        private var route: Pair<String, List<Pair<Double, Double>>>? = null
        private var positionAt = -1L
        private var navigationAt = -1L
        private var positionSeq = -1.0
        private var navigationSeq = -1.0
        val rejections = mutableListOf<String>()

        fun clear() {
            position = null; navigation = null; route = null
            positionAt = -1; navigationAt = -1; positionSeq = -1.0; navigationSeq = -1.0
        }

        fun accept(type: Int, data: JsonObject): Boolean {
            Schema.validate(type, data)?.let { rejections += it; return false }
            if (type == 3) {
                val pts = Polyline6.decode((data["geometry"] as JsonPrimitive).content) ?: return false
                route = (data["route_id"] as JsonPrimitive).content to pts
                return true
            }
            if (type != 1 && type != 2) return false
            val now = nowMs().toDouble()
            val stamp = (data["timestamp_ms"] as JsonPrimitive).doubleOrNull!!
            if (stamp < now - 30_000 || stamp > now + 30_000) {
                rejections += "timestamp outside ±30 s"; return false
            }
            val seq = (data["sequence"] as JsonPrimitive).doubleOrNull!!
            val last = if (type == 1) positionSeq else navigationSeq
            if (seq <= last) {
                rejections += "sequence not increasing"; return false
            }
            if (type == 2) {
                fun len(k: String) = (data[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.length ?: 0
                if (len("route_id") > 128 || len("street") > 512 || len("maneuver") > 64) {
                    rejections += "field too long"; return false
                }
            }
            if (type == 1) {
                positionSeq = seq; position = data; positionAt = nowMs()
            } else {
                navigationSeq = seq; navigation = data; navigationAt = nowMs()
                if ((data["active"] as JsonPrimitive).booleanOrNull == false) route = null
            }
            return true
        }

        data class Snapshot(
            val positionValid: Boolean,
            val navigationValid: Boolean,
            val navigationReady: Boolean,
            val routeReady: Boolean,
            val routeId: String?,
            val routePoints: Int,
        )

        fun snapshot(connected: Boolean): Snapshot {
            val now = nowMs()
            val pos = connected && positionAt >= 0 && now - positionAt < 5000
            val nav = connected && navigationAt >= 0 && now - navigationAt < 5000
            val active = nav && (navigation?.get("active") as? JsonPrimitive)?.booleanOrNull == true
            val navRoute = (navigation?.get("route_id") as? JsonPrimitive)?.content
            val ready = active && route != null && route!!.first == navRoute
            return Snapshot(pos, nav, active, ready, if (ready) route!!.first else null, if (ready) route!!.second.size else 0)
        }

        fun lastPosition() = position
        fun lastNavigation() = navigation
    }

    fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject
}
