package com.visteon.connect.domain.guidance

import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.Maneuver
import kotlinx.coroutines.flow.StateFlow

enum class GuidanceStatus { IDLE, NAVIGATING, OFF_ROUTE, REROUTING, ARRIVED }

/** Where the vehicle is along the active route. */
data class RouteProgress(
    /** Position projected onto the route. */
    val snappedPoint: GeoPoint,
    /** Direction of the route at the snapped point, degrees from north. */
    val routeBearingDeg: Double,
    /** Perpendicular distance between the raw fix and the route. */
    val distanceFromRouteM: Double,
    val distanceAlongM: Double,
    val remainingDistanceM: Double,
    val remainingDurationS: Double,
    /** Index into Route.maneuvers of the next maneuver to perform. */
    val upcomingIndex: Int,
    val upcoming: Maneuver,
    /** The maneuver after [upcoming], for "then …" hints. */
    val following: Maneuver?,
    val distanceToUpcomingM: Double,
    /** Distance from [upcoming] to [following], used to decide on "then" hints. */
    val upcomingToFollowingM: Double?,
    /** Index of the route segment the vehicle is on. */
    val segmentIndex: Int,
    /** The vehicle hasn't reached this route yet (e.g. started inside a campus or car park). */
    val joining: Boolean = false,
)

data class GuidanceState(
    val status: GuidanceStatus = GuidanceStatus.IDLE,
    val progress: RouteProgress? = null,
    /** Latest raw fix used by guidance. */
    val fix: LocationFix? = null,
    /** Route ahead of the vehicle (for drawing); empty when idle. */
    val remainingGeometry: List<GeoPoint> = emptyList(),
    /** User-visible problem, e.g. a failed reroute. */
    val message: String? = null,
    val muted: Boolean = false,
    /** Destination name for the arrival screen. */
    val destinationName: String? = null,
    val units: DistanceUnit = DistanceUnit.METRIC,
)

/** Live guidance consumed by UI, notifications and (Phase 5) the BLE cluster link. */
interface GuidanceRepository {
    val state: StateFlow<GuidanceState>

    fun setMuted(muted: Boolean)
}

/** Text-to-speech output. Implementations handle audio focus and engine lifecycle. */
interface VoiceAnnouncer {
    fun speak(text: String)

    fun stop()
}
