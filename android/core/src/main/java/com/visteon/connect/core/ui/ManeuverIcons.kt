package com.visteon.connect.core.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.DirectionsBoat
import androidx.compose.material.icons.filled.ForkLeft
import androidx.compose.material.icons.filled.ForkRight
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.RampLeft
import androidx.compose.material.icons.filled.RampRight
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.UTurnRight
import androidx.compose.ui.graphics.vector.ImageVector
import com.visteon.connect.domain.model.ManeuverKind

/** Icon for each maneuver, shared by the route list (Phase 3) and the guidance banner (Phase 4). */
fun ManeuverKind.icon(): ImageVector = when (this) {
    ManeuverKind.DEPART -> Icons.Filled.Navigation
    ManeuverKind.ARRIVE -> Icons.Filled.SportsScore
    ManeuverKind.STRAIGHT, ManeuverKind.CONTINUE, ManeuverKind.KEEP_STRAIGHT, ManeuverKind.RAMP_STRAIGHT -> Icons.Filled.Straight
    ManeuverKind.SLIGHT_RIGHT -> Icons.Filled.TurnSlightRight
    ManeuverKind.RIGHT -> Icons.Filled.TurnRight
    ManeuverKind.SHARP_RIGHT -> Icons.Filled.TurnSharpRight
    ManeuverKind.U_TURN_RIGHT -> Icons.Filled.UTurnRight
    ManeuverKind.U_TURN_LEFT -> Icons.Filled.UTurnLeft
    ManeuverKind.SHARP_LEFT -> Icons.Filled.TurnSharpLeft
    ManeuverKind.LEFT -> Icons.Filled.TurnLeft
    ManeuverKind.SLIGHT_LEFT -> Icons.Filled.TurnSlightLeft
    ManeuverKind.RAMP_RIGHT, ManeuverKind.EXIT_RIGHT -> Icons.Filled.RampRight
    ManeuverKind.RAMP_LEFT, ManeuverKind.EXIT_LEFT -> Icons.Filled.RampLeft
    ManeuverKind.KEEP_RIGHT -> Icons.Filled.ForkRight
    ManeuverKind.KEEP_LEFT -> Icons.Filled.ForkLeft
    ManeuverKind.MERGE, ManeuverKind.MERGE_LEFT, ManeuverKind.MERGE_RIGHT -> Icons.Filled.Merge
    ManeuverKind.ROUNDABOUT_ENTER, ManeuverKind.ROUNDABOUT_EXIT -> Icons.AutoMirrored.Filled.RotateLeft
    ManeuverKind.FERRY_ENTER, ManeuverKind.FERRY_EXIT -> Icons.Filled.DirectionsBoat
    ManeuverKind.OTHER -> Icons.Filled.Straight
}
