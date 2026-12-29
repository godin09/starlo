package com.visteon.connect.domain.guidance

import com.visteon.connect.domain.geo.Geo
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.Route
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sqrt

data class GuidanceConfig(
    /** Base off-route distance; GPS accuracy is added on top. */
    val offRouteBaseM: Double = 30.0,
    /** Cap on how much poor accuracy can widen the corridor. */
    val maxAccuracyAllowanceM: Double = 50.0,
    /** Consecutive off-route fixes required (rejects single GPS jumps). */
    val offRouteFixes: Int = 3,
    /** ...spanning at least this long. */
    val offRouteMinMs: Long = 3_000,
    /** Driving against the route direction this many fixes in a row counts as off-route. */
    val wrongWayFixes: Int = 5,
    val wrongWayMinSpeedMps: Float = 5f,
    val arrivalRadiusM: Double = 25.0,
    /** Search window ahead of the last known position, to avoid snapping to a later part of a looping route. */
    val lookAheadM: Double = 2_000.0,
    val lookBehindM: Double = 150.0,
    /**
     * Until the route has been reached once, being outside the corridor only means "not there yet".
     * Reroute then only after travelling this far (plus GPS accuracy) without reaching it.
     */
    val joinRerouteDistanceM: Double = 150.0,
)

data class GuidanceUpdate(
    val progress: RouteProgress,
    /** Confirmed off-route (debounced): time to reroute. */
    val offRoute: Boolean,
    val arrived: Boolean,
)

/**
 * Pure route-following logic: snapping, remaining distance and time, upcoming maneuver,
 * off-route and arrival detection. One instance per route; feed it every fix in order.
 */
class GuidanceEngine(
    val route: Route,
    private val destination: GeoPoint,
    private val config: GuidanceConfig = GuidanceConfig(),
) {
    private val pts = route.geometry
    private val cum = DoubleArray(pts.size)
    private val maneuverAlong: DoubleArray
    val totalM: Double

    private var lastAlong = 0.0
    private var offCount = 0
    private var firstOffMs = 0L
    private var wrongWayCount = 0

    /** True once the vehicle has been on this route. */
    private var joined = false
    private var firstPoint: GeoPoint? = null

    init {
        require(pts.size >= 2) { "Route needs at least 2 points" }
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + Geo.distanceM(pts[i - 1], pts[i])
        totalM = cum.last()
        maneuverAlong = DoubleArray(route.maneuvers.size) { i ->
            cum[route.maneuvers[i].beginShapeIndex.coerceIn(0, pts.lastIndex)]
        }
    }

    fun update(fix: LocationFix): GuidanceUpdate {
        val p = GeoPoint(fix.latitude, fix.longitude)
        val start = firstPoint ?: p.also { firstPoint = it }
        var snap = snap(p, (lastAlong - config.lookBehindM).coerceAtLeast(0.0), lastAlong + config.lookAheadM)
        if (snap.distanceM > 100) {
            // Lost track (tunnel exit, big jump): search the whole route.
            val full = snap(p, 0.0, totalM)
            if (full.distanceM < snap.distanceM) snap = full
        }

        val corridor = config.offRouteBaseM + (fix.accuracyM?.toDouble() ?: 10.0).coerceIn(5.0, config.maxAccuracyAllowanceM)
        val outside = snap.distanceM > corridor
        if (outside) {
            if (offCount == 0) firstOffMs = fix.elapsedRealtimeMs
            offCount++
        } else {
            offCount = 0
            joined = true
            lastAlong = snap.alongM // only advance progress while actually on the route
        }

        val speed = fix.speedMps ?: 0f
        val heading = fix.bearingDeg
        wrongWayCount = if (!outside && heading != null && speed >= config.wrongWayMinSpeedMps &&
            angleDiff(heading.toDouble(), snap.bearingDeg) > 135
        ) wrongWayCount + 1 else 0

        val movedAway = Geo.distanceM(start, p) >= config.joinRerouteDistanceM + (fix.accuracyM?.toDouble() ?: 10.0)
        val offRoute = ((joined || movedAway) && offCount >= config.offRouteFixes &&
            fix.elapsedRealtimeMs - firstOffMs >= config.offRouteMinMs) ||
            wrongWayCount >= config.wrongWayFixes

        val along = if (outside) lastAlong else snap.alongM
        val progress = progressAt(along, snap, if (outside) pointAt(along) else snap.point).copy(joining = !joined)
        val arrived = !outside && (progress.remainingDistanceM <= config.arrivalRadiusM ||
            Geo.distanceM(p, destination) <= config.arrivalRadiusM)
        return GuidanceUpdate(progress, offRoute = offRoute && !arrived, arrived = arrived)
    }

    /** Route ahead of [progress], starting at the snapped point. */
    fun remainingGeometry(progress: RouteProgress): List<GeoPoint> =
        listOf(progress.snappedPoint) + pts.subList((progress.segmentIndex + 1).coerceAtMost(pts.size), pts.size)

    private fun progressAt(along: Double, snap: Snap, point: GeoPoint): RouteProgress {
        val ms = route.maneuvers
        // Current maneuver segment k: the last maneuver whose start we've passed.
        var k = 0
        for (i in ms.indices) if (maneuverAlong[i] <= along + 0.5) k = i else break
        val upcomingIdx = (k + 1).coerceAtMost(ms.lastIndex)
        val segEnd = if (k + 1 <= ms.lastIndex) maneuverAlong[k + 1] else totalM
        val segLen = (segEnd - maneuverAlong[k]).coerceAtLeast(1e-6)
        val fracLeft = ((segEnd - along) / segLen).coerceIn(0.0, 1.0)
        var remainingS = ms[k].durationS * fracLeft
        for (i in k + 1..ms.lastIndex) remainingS += ms[i].durationS

        val followingIdx = upcomingIdx + 1
        return RouteProgress(
            snappedPoint = point,
            routeBearingDeg = snap.bearingDeg,
            distanceFromRouteM = snap.distanceM,
            distanceAlongM = along,
            remainingDistanceM = (totalM - along).coerceAtLeast(0.0),
            remainingDurationS = remainingS,
            upcomingIndex = upcomingIdx,
            upcoming = ms[upcomingIdx],
            following = ms.getOrNull(followingIdx),
            distanceToUpcomingM = (maneuverAlong[upcomingIdx] - along).coerceAtLeast(0.0),
            upcomingToFollowingM = if (followingIdx <= ms.lastIndex) maneuverAlong[followingIdx] - maneuverAlong[upcomingIdx] else null,
            segmentIndex = segmentAt(along),
        )
    }

    private data class Snap(val segment: Int, val point: GeoPoint, val distanceM: Double, val alongM: Double, val bearingDeg: Double)

    private fun snap(p: GeoPoint, fromAlong: Double, toAlong: Double): Snap {
        var best: Snap? = null
        val startSeg = segmentAt(fromAlong)
        var i = startSeg
        while (i < pts.size - 1 && (i == startSeg || cum[i] <= toAlong)) {
            val a = pts[i]
            val b = pts[i + 1]
            // Local flat projection around the fix: plenty accurate at segment scale.
            val kx = METERS_PER_DEG * cos(Math.toRadians(p.latitude))
            val ax = (a.longitude - p.longitude) * kx
            val ay = (a.latitude - p.latitude) * METERS_PER_DEG
            val bx = (b.longitude - p.longitude) * kx
            val by = (b.latitude - p.latitude) * METERS_PER_DEG
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            val d = sqrt(px * px + py * py)
            if (best == null || d < best.distanceM - 0.01) {
                val segLen = cum[i + 1] - cum[i]
                best = Snap(
                    segment = i,
                    point = GeoPoint(a.latitude + t * (b.latitude - a.latitude), a.longitude + t * (b.longitude - a.longitude)),
                    distanceM = d,
                    alongM = cum[i] + t * segLen,
                    bearingDeg = (Math.toDegrees(atan2(dx, dy)) + 360) % 360,
                )
            }
            i++
        }
        return best!!
    }

    private fun segmentAt(along: Double): Int {
        // Binary search: last i with cum[i] <= along, clamped to a valid segment start.
        var lo = 0
        var hi = pts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (cum[mid] <= along) lo = mid else hi = mid - 1
        }
        return lo.coerceAtMost(pts.size - 2)
    }

    private fun pointAt(along: Double): GeoPoint {
        val i = segmentAt(along)
        val len = cum[i + 1] - cum[i]
        val t = if (len == 0.0) 0.0 else ((along - cum[i]) / len).coerceIn(0.0, 1.0)
        val a = pts[i]
        val b = pts[i + 1]
        return GeoPoint(a.latitude + t * (b.latitude - a.latitude), a.longitude + t * (b.longitude - a.longitude))
    }

    companion object {
        private const val METERS_PER_DEG = 111_195.0

        fun angleDiff(a: Double, b: Double): Double {
            val d = abs(((a - b) % 360 + 360) % 360)
            return if (d > 180) 360 - d else d
        }
    }
}
