package com.visteon.connect.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.visteon.connect.core.format.Formatters
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.icon
import com.visteon.connect.domain.guidance.GuidanceRepository
import com.visteon.connect.domain.guidance.GuidanceStatus

/**
 * Shown while a trip is running and the live map isn't on screen. It only opens the map: it reads the
 * app-level guidance state and can't end the trip.
 */
@Composable
fun ReturnToNavigationBar(guidance: GuidanceRepository, insetBottom: Boolean, onClick: () -> Unit) {
    val g by guidance.state.collectAsStateWithLifecycle()
    if (g.status == GuidanceStatus.IDLE) return
    val p = g.progress
    Surface(onClick = onClick, color = VcColors.Gold, contentColor = VcColors.Black, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .then(if (insetBottom) Modifier.navigationBarsPadding() else Modifier)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (p != null && !p.joining) p.upcoming.kind.icon() else Icons.Filled.Navigation,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        g.status == GuidanceStatus.ARRIVED -> "Arrived at ${g.destinationName ?: "destination"}"
                        g.status == GuidanceStatus.REROUTING -> "Rerouting…"
                        g.status == GuidanceStatus.OFF_ROUTE -> "Off route"
                        p == null -> "Navigating to ${g.destinationName ?: "destination"}"
                        p.joining -> "Head to the route"
                        else -> "${Formatters.distance(p.distanceToUpcomingM, g.units)} · ${p.upcoming.streetNames.firstOrNull() ?: p.upcoming.instruction.trimEnd('.')}"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (p != null && g.status != GuidanceStatus.ARRIVED) {
                    Text(
                        "${Formatters.duration(p.remainingDurationS)} · ${Formatters.distance(p.remainingDistanceM, g.units)} left",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
            }
            Text("OPEN", style = MaterialTheme.typography.labelLarge)
        }
    }
}
