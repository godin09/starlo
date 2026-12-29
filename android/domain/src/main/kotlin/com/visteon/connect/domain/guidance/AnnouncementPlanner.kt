package com.visteon.connect.domain.guidance

import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.ManeuverKind
import com.visteon.connect.domain.model.Route
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Decides what to say and when. Each maneuver gets at most two prompts:
 * an early "In 400 meters, turn left onto X" and a final one about six seconds before the turn.
 * Lead distances scale with speed, so motorway exits are announced earlier than city turns.
 */
class AnnouncementPlanner(private val units: DistanceUnit) {

    private enum class Stage { EARLY, NOW }

    private val spoken = HashSet<Pair<Int, Stage>>()
    private var departSpoken = false
    private var arrivalSpoken = false

    /** Call when a new route replaces the old one (reroute): the departure line is not repeated. */
    fun onNewRoute(rerouted: Boolean) {
        spoken.clear()
        if (!rerouted) departSpoken = false
        arrivalSpoken = false
    }

    /** Next utterance for this progress update, or null. */
    fun next(route: Route, progress: RouteProgress, speedMps: Float?): String? {
        if (!departSpoken) {
            departSpoken = true
            val d = route.maneuvers.firstOrNull()
            return d?.verbalPre ?: d?.instruction
        }
        val i = progress.upcomingIndex
        val m = progress.upcoming
        val d = progress.distanceToUpcomingM
        val v = max(speedMps ?: 0f, 8f).toDouble() // assume at least ~30 km/h so prompts aren't too late
        val nowLead = max(40.0, v * 6.0)
        val earlyLead = when {
            v > 22 -> 1_600.0 // motorway
            v > 14 -> 800.0
            else -> 400.0
        }

        if (m.kind == ManeuverKind.ARRIVE) {
            if (d <= nowLead && (i to Stage.NOW) !in spoken) {
                spoken += i to Stage.NOW
                return m.verbalAlert ?: "Your destination is ahead."
            }
        } else if (d <= nowLead) {
            if ((i to Stage.NOW) !in spoken) {
                spoken += i to Stage.NOW
                spoken += i to Stage.EARLY
                val base = m.verbalPre ?: m.instruction
                return withThen(base, progress)
            }
        } else if (d <= earlyLead && d > nowLead * 1.5 && (i to Stage.EARLY) !in spoken) {
            spoken += i to Stage.EARLY
            val action = (m.verbalAlert ?: m.instruction).trim().replaceFirstChar { it.lowercase(Locale.US) }
            return "In ${SpokenDistance.phrase(d, units)}, $action"
        }
        return null
    }

    fun arrival(destinationName: String?): String? {
        if (arrivalSpoken) return null
        arrivalSpoken = true
        return if (destinationName.isNullOrBlank()) "You have arrived at your destination."
        else "You have arrived at $destinationName."
    }

    /** "Turn left. Then turn right." when the next turn follows closely. */
    private fun withThen(base: String, p: RouteProgress): String {
        val f = p.following ?: return base
        val gap = p.upcomingToFollowingM ?: return base
        if (gap > 150 || f.kind == ManeuverKind.ARRIVE || base.contains(" Then ", ignoreCase = true)) return base
        val next = (f.verbalAlert ?: f.instruction).trim().replaceFirstChar { it.lowercase(Locale.US) }
        return "${base.trimEnd('.')}. Then $next"
    }
}

object SpokenDistance {
    fun phrase(meters: Double, units: DistanceUnit): String = when (units) {
        DistanceUnit.METRIC -> when {
            meters < 1_000 -> "${roundTo(meters, if (meters < 300) 50 else 100)} meters"
            else -> {
                val km = (meters / 100).roundToInt() / 10.0
                if (km % 1.0 == 0.0) "${km.toInt()} kilometer${if (km == 1.0) "" else "s"}" else "$km kilometers"
            }
        }
        DistanceUnit.IMPERIAL -> {
            val miles = meters / 1609.344
            when {
                miles < 0.15 -> "${roundTo(meters * 3.28084, if (meters < 100) 50 else 100)} feet"
                miles < 0.375 -> "a quarter mile"
                miles < 0.625 -> "half a mile"
                miles < 0.875 -> "three quarters of a mile"
                else -> {
                    val m = (miles * 2).roundToInt() / 2.0
                    if (m == 1.0) "1 mile" else if (m % 1.0 == 0.0) "${m.toInt()} miles" else "$m miles"
                }
            }
        }
    }

    private fun roundTo(v: Double, step: Int): Int = max(step, ((v / step).roundToInt() * step))
}
