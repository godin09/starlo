package com.visteon.connect.navigation.route

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.visteon.connect.core.format.Formatters
import com.visteon.connect.core.permissions.AppPermissions
import com.visteon.connect.core.permissions.rememberPermissionState
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.EmptyState
import com.visteon.connect.core.ui.GhostButton
import com.visteon.connect.core.ui.GoldButton
import com.visteon.connect.core.ui.SectionLabel
import com.visteon.connect.core.ui.icon
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.Route
import com.visteon.connect.navigation.map.CameraFit
import com.visteon.connect.navigation.map.FollowMode
import com.visteon.connect.navigation.map.MapController
import com.visteon.connect.navigation.map.MapLibreView
import com.visteon.connect.navigation.map.RouteOverlay

/** Route planning: alternatives on a map preview, summary, turn list, start. */
@Composable
fun RouteScreen(
    viewModel: RoutePlanningViewModel,
    onBack: () -> Unit,
    onOpenSearch: () -> Unit,
    onStarted: () -> Unit,
) {
    val trip by viewModel.state.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val units by viewModel.units.collectAsStateWithLifecycle()
    val styleUrl by viewModel.styleUrl.collectAsStateWithLifecycle()
    val fix by viewModel.fix.collectAsStateWithLifecycle()
    val destination = trip.destination
    // Android 13+: needed to show the ongoing guidance notification. Guidance works either way.
    val notifications = rememberPermissionState(AppPermissions.notifications, { ctx -> AppPermissions.notifications.all { AppPermissions.isGranted(ctx, it) } })

    if (destination == null) {
        Box(Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.Filled.Navigation,
                title = "No destination",
                message = "Choose where you want to go to plan a route.",
                action = { GoldButton("Choose destination", onClick = onOpenSearch, icon = Icons.Filled.Search) },
            )
        }
        return
    }

    val controller = remember { MapController() }
    val routes = trip.routes
    val selected = trip.route
    val overlay = selected?.let {
        RouteOverlay(
            selected = it.geometry,
            alternatives = routes.filterIndexed { i, _ -> i != trip.selectedRoute }.map { r -> r.geometry },
            destination = destination.point,
        )
    } ?: RouteOverlay(selected = emptyList(), destination = destination.point)

    BoxWithConstraints(Modifier.fillMaxSize().background(VcColors.Black)) {
        val panelMax = maxHeight * 0.58f
        // Map behind everything; padding keeps the fitted route clear of the panel.
        styleUrl?.let { url ->
            MapLibreView(
                styleUrl = url,
                fix = fix,
                showLocation = fix != null,
                followMode = FollowMode.FREE,
                controller = controller,
                initialCamera = null,
                onUserPanned = {},
                onCameraIdle = {},
                onStyleLoaded = {},
                onStyleFailed = {},
                route = overlay,
                fitTo = CameraFit(
                    points = selected?.geometry ?: listOf(destination.point),
                    key = trip.selectedRoute * 31 + routes.size,
                    paddingTop = 96.dp,
                    paddingBottom = panelMax + 24.dp,
                ),
                modifier = Modifier.fillMaxSize(),
            )
        }

        Surface(
            onClick = { viewModel.cancel(); onBack() },
            shape = CircleShape,
            color = VcColors.Charcoal.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, VcColors.OutlineSoft),
            modifier = Modifier.statusBarsPadding().padding(16.dp).size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Cancel route", tint = VcColors.TextPrimary)
            }
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = panelMax)
                .animateContentSize(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = VcColors.Charcoal,
            border = BorderStroke(1.dp, VcColors.OutlineSoft),
        ) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(width = 40.dp, height = 4.dp).background(VcColors.Outline, CircleShape))
                Spacer(Modifier.height(14.dp))
                Text(destination.name, style = MaterialTheme.typography.titleLarge, color = VcColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (destination.address.isNotBlank()) {
                    Text(destination.address, style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(16.dp))

                when {
                    loading -> {
                        Text("Finding the best routes…", style = MaterialTheme.typography.bodyMedium, color = VcColors.TextSecondary)
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = VcColors.Gold, trackColor = VcColors.OutlineSoft)
                    }
                    trip.error != null -> {
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(Icons.Filled.ErrorOutline, null, tint = VcColors.Negative)
                            Spacer(Modifier.width(10.dp))
                            Text(trip.error!!, style = MaterialTheme.typography.bodyMedium, color = VcColors.TextPrimary)
                        }
                        Spacer(Modifier.height(14.dp))
                        GhostButton("Try again", onClick = viewModel::plan, icon = Icons.Filled.Refresh, modifier = Modifier.fillMaxWidth())
                    }
                    routes.isNotEmpty() -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            routes.forEachIndexed { i, r ->
                                RouteOption(r, selected = i == trip.selectedRoute, fastest = r === routes.minBy { it.durationS }, units = units) {
                                    viewModel.selectRoute(i)
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        GoldButton(
                            "Start",
                            onClick = {
                                if (!notifications.granted) notifications.request()
                                viewModel.start()
                                onStarted()
                            },
                            icon = Icons.Filled.Navigation,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        selected?.let { Steps(it, units) }
                        Text(
                            "Routing © OpenStreetMap contributors, Valhalla",
                            style = MaterialTheme.typography.labelSmall,
                            color = VcColors.TextMuted,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteOption(route: Route, selected: Boolean, fastest: Boolean, units: DistanceUnit, onClick: () -> Unit) {
    val now = remember { System.currentTimeMillis() }
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (selected) VcColors.CharcoalHigh else VcColors.Charcoal,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) VcColors.Gold else VcColors.OutlineSoft),
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        Formatters.duration(route.durationS),
                        style = MaterialTheme.typography.headlineSmall,
                        color = if (selected) VcColors.GoldBright else VcColors.TextPrimary,
                    )
                    if (fastest) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "FASTEST",
                            style = MaterialTheme.typography.labelSmall,
                            color = VcColors.Black,
                            modifier = Modifier.background(VcColors.Gold, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    "${Formatters.distance(route.distanceM, units)} · ${route.summary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = VcColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Arrive", style = MaterialTheme.typography.labelSmall, color = VcColors.TextMuted)
                Text(Formatters.arrivalTime(now, route.durationS), style = MaterialTheme.typography.titleMedium, color = VcColors.TextPrimary)
            }
        }
    }
}

@Composable
private fun Steps(route: Route, units: DistanceUnit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Text(if (expanded) "Hide steps" else "Show ${route.maneuvers.size} steps", color = VcColors.Gold)
        Spacer(Modifier.width(4.dp))
        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = VcColors.Gold)
    }
    if (!expanded) return
    SectionLabel("Turn by turn", Modifier.padding(vertical = 8.dp))
    route.maneuvers.forEach { m ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).background(VcColors.CharcoalHigh, CircleShape), contentAlignment = Alignment.Center) {
                Icon(m.kind.icon(), contentDescription = null, tint = VcColors.Gold, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Text(m.instruction, style = MaterialTheme.typography.bodyMedium, color = VcColors.TextPrimary, modifier = Modifier.weight(1f))
            if (m.lengthM > 0) {
                Spacer(Modifier.width(10.dp))
                Text(Formatters.distance(m.lengthM, units).toString(), style = MaterialTheme.typography.labelMedium, color = VcColors.TextSecondary)
            }
        }
    }
}
