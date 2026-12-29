package com.visteon.connect.core.format

import com.visteon.connect.domain.model.DistanceUnit
import java.util.Locale
import kotlin.math.roundToInt

/** Unit-aware display formatting shared by the dashboard, map and guidance screens. */
object Formatters {

    data class Value(val number: String, val unit: String) {
        override fun toString() = "$number $unit"
    }

    fun speed(mps: Float?, unit: DistanceUnit): Value {
        val u = if (unit == DistanceUnit.METRIC) "km/h" else "mph"
        if (mps == null || mps.isNaN() || mps < 0f) return Value("—", u)
        val v = if (unit == DistanceUnit.METRIC) mps * 3.6f else mps * 2.236936f
        // Below walking pace GPS speed is mostly noise; show 0 rather than a jittering 1–2.
        val shown = if (v < 2f) 0 else v.roundToInt()
        return Value(shown.toString(), u)
    }

    fun distance(meters: Double?, unit: DistanceUnit): Value {
        if (meters == null || meters.isNaN() || meters < 0) return Value("—", if (unit == DistanceUnit.METRIC) "m" else "mi")
        return if (unit == DistanceUnit.METRIC) {
            when {
                meters < 1_000 -> Value(roundTo(meters, if (meters < 100) 5 else 10).toString(), "m")
                meters < 10_000 -> Value(String.format(Locale.US, "%.1f", meters / 1000), "km")
                else -> Value((meters / 1000).roundToInt().toString(), "km")
            }
        } else {
            val feet = meters * 3.28084
            val miles = meters / 1609.344
            when {
                feet < 1_000 -> Value(roundTo(feet, if (feet < 300) 10 else 50).toString(), "ft")
                miles < 10 -> Value(String.format(Locale.US, "%.1f", miles), "mi")
                else -> Value(miles.roundToInt().toString(), "mi")
            }
        }
    }

    fun accuracy(meters: Float?, unit: DistanceUnit): String {
        if (meters == null) return "accuracy unknown"
        return "± " + distance(meters.toDouble(), unit).toString()
    }

    private val cardinals = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

    fun cardinal(bearingDeg: Float?): String {
        if (bearingDeg == null || bearingDeg.isNaN()) return "—"
        val normalized = ((bearingDeg % 360f) + 360f) % 360f
        return cardinals[((normalized + 22.5f) / 45f).toInt() % 8]
    }

    fun coordinate(lat: Double, lon: Double): String =
        String.format(Locale.US, "%.5f, %.5f", lat, lon)

    fun age(ms: Long): String = when {
        ms < 2_000 -> "just now"
        ms < 60_000 -> "${ms / 1000} s ago"
        ms < 3_600_000 -> "${ms / 60_000} min ago"
        else -> "${ms / 3_600_000} h ago"
    }

    /** Trip duration: "45 s", "12 min", "1 h 05 min". */
    fun duration(seconds: Double): String {
        if (seconds.isNaN() || seconds < 0) return "—"
        val totalMin = (seconds / 60.0).roundToInt()
        return when {
            seconds < 60 -> "${seconds.roundToInt()} s"
            totalMin < 60 -> "$totalMin min"
            else -> String.format(Locale.US, "%d h %02d min", totalMin / 60, totalMin % 60)
        }
    }

    /** Arrival clock time in the device's locale/24h preference. */
    fun arrivalTime(nowEpochMs: Long, durationS: Double, locale: Locale = Locale.getDefault()): String {
        val at = java.time.Instant.ofEpochMilli(nowEpochMs + (durationS * 1000).toLong())
            .atZone(java.time.ZoneId.systemDefault()).toLocalTime()
        return at.format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT).withLocale(locale))
    }

    private fun roundTo(v: Double, step: Int): Int = ((v / step).roundToInt() * step)
}
