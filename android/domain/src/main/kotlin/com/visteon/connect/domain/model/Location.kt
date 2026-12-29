package com.visteon.connect.domain.model

data class GeoPoint(val latitude: Double, val longitude: Double)

/** A real position fix from the device's location providers. */
data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    /** Horizontal accuracy radius (68%), metres. */
    val accuracyM: Float?,
    /** Ground speed, metres per second. */
    val speedMps: Float?,
    /** Direction of travel, degrees clockwise from true north. */
    val bearingDeg: Float?,
    val altitudeM: Double?,
    /** Source provider: "gps", "network", "fused". */
    val provider: String,
    /** Wall-clock time of the fix. */
    val timeEpochMs: Long,
    /** Monotonic time of the fix, used for age calculations immune to clock changes. */
    val elapsedRealtimeMs: Long,
) {
    val point: GeoPoint get() = GeoPoint(latitude, longitude)

    fun ageMs(nowElapsedRealtimeMs: Long): Long = (nowElapsedRealtimeMs - elapsedRealtimeMs).coerceAtLeast(0)
}

/**
 * How aggressively to use the GPS. Each screen picks the cheapest profile that serves it,
 * and updates stop entirely when nobody is collecting.
 */
enum class LocationProfile(val intervalMs: Long, val minDistanceM: Float, val highAccuracy: Boolean) {
    /** Dashboard readout: low power. */
    DASHBOARD(intervalMs = 5_000, minDistanceM = 10f, highAccuracy = false),

    /** Visible live map: smooth puck movement. */
    MAP(intervalMs = 1_000, minDistanceM = 0f, highAccuracy = true),

    /** Active turn-by-turn guidance (Phase 4). */
    NAVIGATION(intervalMs = 1_000, minDistanceM = 0f, highAccuracy = true),
}
