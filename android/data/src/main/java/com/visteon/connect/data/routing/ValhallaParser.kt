package com.visteon.connect.data.routing

import com.visteon.connect.domain.geo.Polyline
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.Maneuver
import com.visteon.connect.domain.model.ManeuverKind
import com.visteon.connect.domain.model.Route
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Parses Valhalla `/route` responses (units = kilometers, shape = polyline6). */
internal object ValhallaParser {

    /** Primary trip followed by `alternates[].trip`. */
    fun parseRoutes(body: String): List<Route> {
        val root = Json.parseToJsonElement(body).jsonObject
        val trips = buildList {
            root["trip"]?.let { add(it.jsonObject) }
            (root["alternates"] as? JsonArray)?.forEach { alt -> alt.jsonObject["trip"]?.let { add(it.jsonObject) } }
        }
        return trips.map(::parseTrip)
    }

    /** Human-readable message from a Valhalla error body, or null if it isn't one. */
    fun parseError(body: String): String? = runCatching {
        val o = Json.parseToJsonElement(body).jsonObject
        val msg = o.str("error") ?: return null
        when (o.int("error_code")) {
            // Common, user-actionable cases
            171, 170 -> "No road found near your position or the destination"
            442 -> "No route found between these points"
            154 -> "Route is too long for this routing server"
            else -> msg.replaceFirstChar { it.uppercase() }
        }
    }.getOrNull()

    private fun parseTrip(trip: JsonObject): Route {
        val geometry = ArrayList<GeoPoint>()
        val maneuvers = ArrayList<Maneuver>()
        val legs = trip["legs"]?.jsonArray ?: JsonArray(emptyList())
        for (legEl in legs) {
            val leg = legEl.jsonObject
            val shape = Polyline.decode(leg.str("shape").orEmpty(), precision = 6)
            // Legs share their joining point; drop the duplicate when concatenating.
            val offset = if (geometry.isEmpty()) 0 else geometry.size - 1
            geometry.addAll(if (geometry.isEmpty()) shape else shape.drop(1))
            leg["maneuvers"]?.jsonArray?.forEach { m ->
                maneuvers += parseManeuver(m.jsonObject, offset)
            }
        }
        val summary = trip["summary"]?.jsonObject
        val distanceM = (summary?.double("length") ?: 0.0) * 1000.0
        val durationS = summary?.double("time") ?: 0.0
        return Route(
            geometry = geometry,
            distanceM = distanceM,
            durationS = durationS,
            maneuvers = maneuvers,
            summary = viaLabel(maneuvers),
        )
    }

    private fun parseManeuver(m: JsonObject, offset: Int) = Maneuver(
        kind = kindOf(m.int("type") ?: 0),
        instruction = m.str("instruction").orEmpty(),
        verbalAlert = m.str("verbal_transition_alert_instruction"),
        verbalPre = m.str("verbal_pre_transition_instruction"),
        verbalPost = m.str("verbal_post_transition_instruction"),
        streetNames = (m["street_names"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
        lengthM = (m.double("length") ?: 0.0) * 1000.0,
        durationS = m.double("time") ?: 0.0,
        beginShapeIndex = (m.int("begin_shape_index") ?: 0) + offset,
        endShapeIndex = (m.int("end_shape_index") ?: 0) + offset,
        roundaboutExitCount = m.int("roundabout_exit_count"),
    )

    /** "via <street>": the named road the route spends the longest distance on. */
    private fun viaLabel(maneuvers: List<Maneuver>): String {
        val best = maneuvers
            .filter { it.streetNames.isNotEmpty() && it.kind != ManeuverKind.ARRIVE }
            .groupBy { it.streetNames.first() }
            .maxByOrNull { (_, ms) -> ms.sumOf { it.lengthM } }
            ?.key
        return best?.let { "via $it" } ?: "Fastest route"
    }

    /** Valhalla maneuver type codes → app maneuver kinds. */
    fun kindOf(type: Int): ManeuverKind = when (type) {
        1, 2, 3 -> ManeuverKind.DEPART
        4, 5, 6 -> ManeuverKind.ARRIVE
        7, 8 -> ManeuverKind.CONTINUE
        9 -> ManeuverKind.SLIGHT_RIGHT
        10 -> ManeuverKind.RIGHT
        11 -> ManeuverKind.SHARP_RIGHT
        12 -> ManeuverKind.U_TURN_RIGHT
        13 -> ManeuverKind.U_TURN_LEFT
        14 -> ManeuverKind.SHARP_LEFT
        15 -> ManeuverKind.LEFT
        16 -> ManeuverKind.SLIGHT_LEFT
        17 -> ManeuverKind.RAMP_STRAIGHT
        18 -> ManeuverKind.RAMP_RIGHT
        19 -> ManeuverKind.RAMP_LEFT
        20 -> ManeuverKind.EXIT_RIGHT
        21 -> ManeuverKind.EXIT_LEFT
        22 -> ManeuverKind.KEEP_STRAIGHT
        23 -> ManeuverKind.KEEP_RIGHT
        24 -> ManeuverKind.KEEP_LEFT
        25 -> ManeuverKind.MERGE
        26 -> ManeuverKind.ROUNDABOUT_ENTER
        27 -> ManeuverKind.ROUNDABOUT_EXIT
        28 -> ManeuverKind.FERRY_ENTER
        29 -> ManeuverKind.FERRY_EXIT
        37 -> ManeuverKind.MERGE_RIGHT
        38 -> ManeuverKind.MERGE_LEFT
        else -> ManeuverKind.OTHER
    }

    private fun JsonObject.prim(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
    private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = prim(key)?.intOrNull
    private fun JsonObject.double(key: String): Double? = prim(key)?.doubleOrNull
}
