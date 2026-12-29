package com.visteon.connect.domain.model

/** A geocoded place the user can navigate to. */
data class Place(
    /** Stable id from the provider (e.g. "osm:N:12345"), used to de-duplicate recents. */
    val id: String,
    val name: String,
    /** One-line address/context, e.g. "Pariser Platz, Berlin, Germany". */
    val address: String,
    val point: GeoPoint,
    val category: String? = null,
)

enum class ManeuverKind {
    DEPART, ARRIVE, STRAIGHT, CONTINUE,
    SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, U_TURN_RIGHT,
    U_TURN_LEFT, SHARP_LEFT, LEFT, SLIGHT_LEFT,
    RAMP_STRAIGHT, RAMP_RIGHT, RAMP_LEFT,
    EXIT_RIGHT, EXIT_LEFT,
    KEEP_STRAIGHT, KEEP_RIGHT, KEEP_LEFT,
    MERGE, MERGE_RIGHT, MERGE_LEFT,
    ROUNDABOUT_ENTER, ROUNDABOUT_EXIT,
    FERRY_ENTER, FERRY_EXIT,
    OTHER,
}

data class Maneuver(
    val kind: ManeuverKind,
    /** Written instruction, e.g. "Turn left onto Damrak." */
    val instruction: String,
    /** Spoken announcement before reaching the maneuver (Phase 4 TTS). */
    val verbalAlert: String?,
    /** Spoken instruction at the maneuver. */
    val verbalPre: String?,
    /** Spoken after the maneuver, e.g. "Continue for 500 meters." */
    val verbalPost: String?,
    val streetNames: List<String>,
    /** Length of the segment that follows this maneuver, metres. */
    val lengthM: Double,
    val durationS: Double,
    /** Index into [Route.geometry] where this maneuver starts. */
    val beginShapeIndex: Int,
    val endShapeIndex: Int,
    val roundaboutExitCount: Int? = null,
)

data class Route(
    val geometry: List<GeoPoint>,
    val distanceM: Double,
    val durationS: Double,
    val maneuvers: List<Maneuver>,
    /** Short label for picking between alternatives, e.g. "via A10". */
    val summary: String,
)

/** What the trip is doing, shared by search, planning, map and (later) guidance and BLE. */
enum class TripPhase { IDLE, PLANNING, PREVIEW, ACTIVE }

data class TripState(
    /** Identifies one Start; lets guidance tell a new trip from an update (reroute) of the running one. */
    val tripId: Long = 0,
    val phase: TripPhase = TripPhase.IDLE,
    val origin: GeoPoint? = null,
    val destination: Place? = null,
    val routes: List<Route> = emptyList(),
    val selectedRoute: Int = 0,
    val error: String? = null,
) {
    val route: Route? get() = routes.getOrNull(selectedRoute)
}
