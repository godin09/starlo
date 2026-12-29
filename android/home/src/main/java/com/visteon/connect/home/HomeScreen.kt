package com.visteon.connect.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.visteon.connect.core.format.Formatters
import com.visteon.connect.core.permissions.AppPermissions
import com.visteon.connect.core.permissions.rememberPermissionState
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.ClusterRing
import com.visteon.connect.core.ui.GhostButton
import com.visteon.connect.core.ui.SectionLabel
import com.visteon.connect.core.ui.StatusPill
import com.visteon.connect.core.ui.StatusTone
import com.visteon.connect.core.ui.VcCard
import com.visteon.connect.core.ui.Wordmark
import com.visteon.connect.core.ui.presentation
import com.visteon.connect.core.ui.icon
import com.visteon.connect.domain.guidance.GuidanceStatus
import com.visteon.connect.domain.model.DistanceUnit
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenMap: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenCluster: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(VcColors.Charcoal, VcColors.Black, VcColors.Black))),
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(
            Modifier
                .widthIn(max = 1000.dp)
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            val wide = maxWidth >= 640.dp
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Header()
                Spacer(Modifier.height(24.dp))
                AnimatedVisibility(visible, enter = fadeIn() + slideInVertically { it / 6 }) {
                    if (wide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.weight(1f)) { ClusterCard(state, viewModel, onOpenCluster) }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                DestinationCard(viewModel, state.units, onOpenSearch, onOpenMap)
                                LocationCard(viewModel, state.units)
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            ClusterCard(state, viewModel, onOpenCluster)
                            DestinationCard(viewModel, state.units, onOpenSearch, onOpenMap)
                            LocationCard(viewModel, state.units)
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                SectionLabel("Quick access")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    QuickTile("Map", Icons.Filled.Map, onOpenMap, Modifier.weight(1f))
                    QuickTile("Search", Icons.Filled.Search, onOpenSearch, Modifier.weight(1f))
                    QuickTile("Cluster", Icons.Filled.Bluetooth, onOpenCluster, Modifier.weight(1f))
                    QuickTile("Diagnostics", Icons.Filled.MonitorHeart, onOpenDiagnostics, Modifier.weight(1f))
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun Header() {
    val greeting = when (LocalTime.now().hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }
    val date = remember { ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM")) }
    Column {
        Wordmark(size = 16.sp)
        Spacer(Modifier.height(20.dp))
        Text(greeting, style = MaterialTheme.typography.displaySmall, color = VcColors.TextPrimary)
        Text(date, style = MaterialTheme.typography.bodyMedium, color = VcColors.TextSecondary)
    }
}

@Composable
private fun ClusterCard(state: HomeUiState, viewModel: HomeViewModel, onOpenCluster: () -> Unit) {
    val ready by viewModel.linkReady.collectAsStateWithLifecycle()
    val stats by viewModel.linkStats.collectAsStateWithLifecycle()
    val p = state.connection.presentation(state.clusterName)
    VcCard(Modifier.fillMaxWidth(), highlighted = p.tone == StatusTone.Positive) {
        SectionLabel("Digital cluster")
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ClusterRing(p, size = 96.dp)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(state.clusterName, style = MaterialTheme.typography.titleLarge, color = VcColors.TextPrimary)
                Spacer(Modifier.height(6.dp))
                StatusPill(p.title, p.tone)
                Spacer(Modifier.height(8.dp))
                Text(p.detail, style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary)
                if (stats.authorizationDenied) {
                    Spacer(Modifier.height(4.dp))
                    Text("Cluster has not authorized this phone", style = MaterialTheme.typography.bodySmall, color = VcColors.Warning)
                } else if (ready) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Sending: ${stats.positionsSent} positions · ${stats.navigationsSent} navigation · ${stats.routesSent} routes",
                        style = MaterialTheme.typography.bodySmall,
                        color = VcColors.Gold,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        GhostButton("Manage connection", onClick = onOpenCluster, icon = Icons.Filled.Bluetooth, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun DestinationCard(viewModel: HomeViewModel, units: DistanceUnit, onOpenSearch: () -> Unit, onOpenMap: () -> Unit) {
    val g by viewModel.guidance.collectAsStateWithLifecycle()
    val p = g.progress
    if (g.status != GuidanceStatus.IDLE) {
        VcCard(Modifier.fillMaxWidth(), highlighted = true) {
            SectionLabel("Navigating")
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(VcColors.Gold, MaterialTheme.shapes.medium), contentAlignment = Alignment.Center) {
                    Icon(
                        p?.upcoming?.kind?.icon() ?: Icons.AutoMirrored.Filled.AltRoute,
                        contentDescription = null,
                        tint = VcColors.Black,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            g.status == GuidanceStatus.ARRIVED -> "Arrived"
                            g.status == GuidanceStatus.REROUTING -> "Rerouting…"
                            p == null -> "Waiting for GPS…"
                            p.joining -> "Head to the route"
                            else -> "${Formatters.distance(p.distanceToUpcomingM, units)} · ${p.upcoming.streetNames.firstOrNull() ?: p.upcoming.instruction.trimEnd('.')}"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = VcColors.TextPrimary,
                        maxLines = 1,
                    )
                    Text(
                        if (p != null) "${Formatters.duration(p.remainingDurationS)} · ${Formatters.distance(p.remainingDistanceM, units)} to ${g.destinationName.orEmpty()}"
                        else g.destinationName.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = VcColors.Gold,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            GhostButton("Open map", onClick = onOpenMap, icon = Icons.Filled.Map, modifier = Modifier.fillMaxWidth())
        }
        return
    }
    VcCard(Modifier.fillMaxWidth()) {
        SectionLabel("Navigation")
        Spacer(Modifier.height(12.dp))
        Text("No active route", style = MaterialTheme.typography.titleMedium, color = VcColors.TextPrimary)
        Spacer(Modifier.height(12.dp))
        Surface(
            onClick = onOpenSearch,
            shape = CircleShape,
            color = VcColors.CharcoalHigh,
            border = BorderStroke(1.dp, VcColors.GoldDim),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null, tint = VcColors.Gold)
                Spacer(Modifier.width(12.dp))
                Text("Where to?", style = MaterialTheme.typography.bodyLarge, color = VcColors.TextSecondary, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = VcColors.TextMuted)
            }
        }
    }
}

@Composable
private fun LocationCard(viewModel: HomeViewModel, units: DistanceUnit) {
    val permission = rememberPermissionState(AppPermissions.location, AppPermissions::hasLocation)
    LaunchedEffect(permission.granted) { viewModel.onLocationPermissionChanged(permission.granted) }
    val fix by viewModel.fix.collectAsStateWithLifecycle()
    val servicesOn by viewModel.locationServicesEnabled.collectAsStateWithLifecycle()

    VcCard(Modifier.fillMaxWidth()) {
        SectionLabel("Location")
        Spacer(Modifier.height(12.dp))
        val f = fix
        if (permission.granted && servicesOn && f != null) {
            val speed = Formatters.speed(f.speedMps, units)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(speed.number, style = MaterialTheme.typography.displaySmall, color = VcColors.TextPrimary)
                Spacer(Modifier.width(6.dp))
                Text(speed.unit, style = MaterialTheme.typography.labelMedium, color = VcColors.TextMuted, modifier = Modifier.padding(bottom = 6.dp))
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text("Heading ${Formatters.cardinal(f.bearingDeg)}", style = MaterialTheme.typography.titleSmall, color = VcColors.Gold)
                    Text(Formatters.accuracy(f.accuracyM, units), style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                Formatters.coordinate(f.latitude, f.longitude) + " · " + f.provider.uppercase(),
                style = MaterialTheme.typography.bodySmall,
                color = VcColors.TextMuted,
            )
            return@VcCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.MyLocation, null, tint = if (permission.granted && servicesOn) VcColors.Gold else VcColors.Warning)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        !permission.granted -> "Location access needed"
                        !servicesOn -> "Location is turned off"
                        else -> "Waiting for GPS…"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = VcColors.TextPrimary,
                )
                Text(
                    when {
                        !permission.granted -> "Needed for the live map and turn-by-turn guidance."
                        !servicesOn -> "Turn on device location in system settings."
                        else -> "A first fix can take up to a minute outdoors."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = VcColors.TextSecondary,
                )
            }
        }
        if (!permission.granted) {
            Spacer(Modifier.height(14.dp))
            GhostButton("Allow location", onClick = permission::request, icon = Icons.Filled.MyLocation, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun QuickTile(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = VcColors.Charcoal,
        border = BorderStroke(1.dp, VcColors.OutlineSoft),
    ) {
        Column(
            Modifier
                .clickable(onClick = onClick)
                .padding(vertical = 16.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(icon, contentDescription = null, tint = VcColors.Gold, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(8.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = VcColors.TextSecondary, maxLines = 1)
        }
    }
}
