package com.visteon.connect.navigation.guidance

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.visteon.connect.core.format.Formatters
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.GoldButton
import com.visteon.connect.core.ui.icon
import com.visteon.connect.domain.guidance.GuidanceState
import com.visteon.connect.domain.guidance.GuidanceStatus
import com.visteon.connect.domain.model.ManeuverKind

/** Top banner: next maneuver icon, distance to it, street, and a "then" hint when turns come close together. */
@Composable
fun ManeuverBanner(state: GuidanceState, modifier: Modifier = Modifier) {
    val p = state.progress
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = VcColors.CharcoalRaised.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, VcColors.GoldDim),
        shadowElevation = 10.dp,
    ) {
        Column {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                when {
                    state.status == GuidanceStatus.REROUTING -> {
                        CircularProgressIndicator(Modifier.size(44.dp), color = VcColors.Gold, strokeWidth = 3.dp)
                        Spacer(Modifier.width(16.dp))
                        Text("Rerouting…", style = MaterialTheme.typography.headlineSmall, color = VcColors.TextPrimary)
                    }
                    state.status == GuidanceStatus.OFF_ROUTE -> {
                        Icon(Icons.AutoMirrored.Filled.AltRoute, null, tint = VcColors.Warning, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text("Off route", style = MaterialTheme.typography.headlineSmall, color = VcColors.TextPrimary)
                            state.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary) }
                        }
                    }
                    p == null -> {
                        CircularProgressIndicator(Modifier.size(36.dp), color = VcColors.Gold, strokeWidth = 3.dp)
                        Spacer(Modifier.width(16.dp))
                        Text("Starting guidance…", style = MaterialTheme.typography.titleLarge, color = VcColors.TextPrimary)
                    }
                    p.joining -> {
                        Icon(Icons.AutoMirrored.Filled.AltRoute, null, tint = VcColors.Gold, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text("Head to the route", style = MaterialTheme.typography.headlineSmall, color = VcColors.TextPrimary)
                            Text(
                                "${Formatters.distance(p.distanceFromRouteM, state.units)} away. Turn-by-turn starts when you reach it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = VcColors.TextSecondary,
                            )
                        }
                    }
                    else -> {
                        AnimatedContent(p.upcoming.kind, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "maneuver") { kind ->
                            Box(Modifier.size(64.dp).background(VcColors.Gold, MaterialTheme.shapes.large), contentAlignment = Alignment.Center) {
                                Icon(kind.icon(), contentDescription = null, tint = VcColors.Black, modifier = Modifier.size(44.dp))
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            val d = Formatters.distance(p.distanceToUpcomingM, state.units)
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(d.number, fontSize = 34.sp, fontWeight = FontWeight.Medium, color = VcColors.TextPrimary)
                                Spacer(Modifier.width(4.dp))
                                Text(d.unit, style = MaterialTheme.typography.titleMedium, color = VcColors.TextSecondary, modifier = Modifier.padding(bottom = 5.dp))
                            }
                            Text(
                                p.upcoming.streetNames.firstOrNull() ?: p.upcoming.instruction.trimEnd('.'),
                                style = MaterialTheme.typography.titleMedium,
                                color = VcColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            val f = p?.following
            val gap = p?.upcomingToFollowingM
            if (state.status == GuidanceStatus.NAVIGATING && p?.joining == false && f != null && gap != null && gap < 300 && f.kind != ManeuverKind.ARRIVE) {
                Row(
                    Modifier.fillMaxWidth().background(VcColors.CharcoalHigh).padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Then", style = MaterialTheme.typography.labelLarge, color = VcColors.TextSecondary)
                    Spacer(Modifier.width(10.dp))
                    Icon(f.kind.icon(), contentDescription = null, tint = VcColors.Gold, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(f.streetNames.firstOrNull().orEmpty(), style = MaterialTheme.typography.bodyMedium, color = VcColors.TextPrimary, maxLines = 1)
                }
            }
        }
    }
}

/** Bottom panel: remaining time, distance and arrival time, plus mute and end. */
@Composable
fun TripPanel(state: GuidanceState, onToggleMute: () -> Unit, onEnd: () -> Unit, modifier: Modifier = Modifier) {
    val p = state.progress
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = VcColors.Charcoal.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, VcColors.OutlineSoft),
        shadowElevation = 10.dp,
    ) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (p != null) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(Formatters.duration(p.remainingDurationS), style = MaterialTheme.typography.headlineSmall, color = VcColors.Positive)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            Formatters.arrivalTime(System.currentTimeMillis(), p.remainingDurationS),
                            style = MaterialTheme.typography.titleMedium,
                            color = VcColors.TextPrimary,
                            modifier = Modifier.padding(bottom = 2.dp),
                        )
                    }
                    Text(
                        "${Formatters.distance(p.remainingDistanceM, state.units)} · ${state.destinationName.orEmpty()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = VcColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(state.destinationName ?: "Navigating", style = MaterialTheme.typography.titleMedium, color = VcColors.TextPrimary)
                    Text("Waiting for GPS…", style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary)
                }
            }
            IconButton(onClick = onToggleMute) {
                Icon(
                    if (state.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (state.muted) "Unmute voice" else "Mute voice",
                    tint = if (state.muted) VcColors.TextMuted else VcColors.Gold,
                )
            }
            TextButton(onClick = onEnd) {
                Text("END", color = VcColors.Negative, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun ArrivedCard(destinationName: String?, onDone: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = VcColors.Charcoal.copy(alpha = 0.98f),
        border = BorderStroke(1.dp, VcColors.Gold),
        shadowElevation = 10.dp,
    ) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(56.dp).background(VcColors.Gold, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.SportsScore, null, tint = VcColors.Black, modifier = Modifier.size(32.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text("You have arrived", style = MaterialTheme.typography.titleLarge, color = VcColors.TextPrimary)
            destinationName?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = VcColors.TextSecondary) }
            Spacer(Modifier.height(16.dp))
            GoldButton("Done", onClick = onDone, modifier = Modifier.fillMaxWidth())
        }
    }
}
