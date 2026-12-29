package com.visteon.connect.navigation.map

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.LocationDisabled
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.visteon.connect.core.format.Formatters
import com.visteon.connect.core.permissions.AppPermissions
import com.visteon.connect.core.permissions.rememberPermissionState
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.GhostButton
import com.visteon.connect.core.ui.GoldButton
import com.visteon.connect.core.ui.PulsingDot
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.TripPhase
import com.visteon.connect.domain.guidance.GuidanceState
import com.visteon.connect.domain.guidance.GuidanceStatus
import com.visteon.connect.navigation.guidance.ArrivedCard
import com.visteon.connect.navigation.guidance.ManeuverBanner
import com.visteon.connect.navigation.guidance.TripPanel

@Composable
fun MapScreen(viewModel: MapViewModel, onOpenSearch: () -> Unit, onOpenSettings: () -> Unit) {
    val permission = rememberPermissionState(AppPermissions.location, AppPermissions::hasLocation)
    LaunchedEffect(permission.granted) { viewModel.onPermissionChanged(permission.granted) }

    val fix by viewModel.fix.collectAsStateWithLifecycle()
    val style by viewModel.style.collectAsStateWithLifecycle()
    val follow by viewModel.followMode.collectAsStateWithLifecycle()
    val servicesOn by viewModel.servicesEnabled.collectAsStateWithLifecycle()
    val styleError by viewModel.styleError.collectAsStateWithLifecycle()
    val locationError by viewModel.locationError.collectAsStateWithLifecycle()
    val units by viewModel.units.collectAsStateWithLifecycle()
    val trip by viewModel.trip.collectAsStateWithLifecycle()
    val controller = remember { MapController() }
    val context = LocalContext.current
    val activeRoute = trip.route?.takeIf { trip.phase == TripPhase.ACTIVE }
    val guidance by viewModel.guidance.collectAsStateWithLifecycle()
    val navigating = guidance.status != GuidanceStatus.IDLE
    // While guiding and on the route, show the puck on the road (snapped) and pointing along it.
    val shownFix = if (navigating) snappedFix(guidance) ?: fix else fix
    val routeOverlay = when {
        navigating && guidance.remainingGeometry.size >= 2 ->
            RouteOverlay(selected = guidance.remainingGeometry, destination = trip.destination?.point)
        activeRoute != null -> RouteOverlay(selected = activeRoute.geometry, destination = trip.destination?.point)
        else -> null
    }

    Box(Modifier.fillMaxSize().background(VcColors.Black)) {
        when (val s = style) {
            is StyleSource.Url -> MapLibreView(
                styleUrl = s.url,
                fix = shownFix,
                showLocation = permission.granted,
                followMode = follow,
                controller = controller,
                initialCamera = viewModel.lastCamera,
                onUserPanned = viewModel::onUserPannedMap,
                onCameraIdle = viewModel::onCameraIdle,
                onStyleLoaded = viewModel::onStyleLoaded,
                onStyleFailed = viewModel::onStyleFailed,
                route = routeOverlay,
                modifier = Modifier.fillMaxSize(),
            )
            StyleSource.MissingKey -> Box(Modifier.align(Alignment.Center).padding(24.dp)) {
                Banner(
                    icon = Icons.Filled.Key,
                    tint = VcColors.Warning,
                    title = "Map API key missing",
                    message = "The style URL contains a {key} placeholder but no map API key is set.",
                    action = { GoldButton("Open settings", onClick = onOpenSettings) },
                )
            }
            null -> Unit
        }

        // Maneuver banner while navigating, otherwise the search bar
        if (navigating && guidance.status != GuidanceStatus.ARRIVED) {
            ManeuverBanner(
                guidance,
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth(),
            )
        } else if (!navigating) Surface(
            onClick = onOpenSearch,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .widthIn(max = 640.dp)
                .fillMaxWidth(),
            shape = CircleShape,
            color = VcColors.Charcoal.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, VcColors.OutlineSoft),
            shadowElevation = 8.dp,
        ) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = VcColors.Gold)
                Spacer(Modifier.width(12.dp))
                Text("Search destination", style = MaterialTheme.typography.bodyLarge, color = VcColors.TextSecondary)
            }
        }

        // Map controls
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(visible = controller.bearing !in -1.0..1.0 && follow != FollowMode.FOLLOW_HEADING, enter = fadeIn(), exit = fadeOut()) {
                MapButton(Icons.Filled.Explore, "Reset north", onClick = controller::resetNorth, iconRotation = -controller.bearing.toFloat())
            }
            MapButton(
                icon = if (guidance.muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                description = if (guidance.muted) "Unmute voice guidance" else "Mute voice guidance",
                onClick = viewModel::toggleMute,
                active = !guidance.muted,
            )
            MapButton(Icons.Filled.Add, "Zoom in", onClick = controller::zoomIn)
            MapButton(Icons.Filled.Remove, "Zoom out", onClick = controller::zoomOut)
            if (permission.granted) {
                MapButton(
                    icon = when (follow) {
                        FollowMode.FREE -> Icons.Filled.MyLocation
                        FollowMode.FOLLOW_HEADING -> Icons.Filled.Navigation
                        FollowMode.FOLLOW_NORTH -> Icons.Filled.GpsFixed
                    },
                    description = when (follow) {
                        FollowMode.FREE -> "Follow my location"
                        FollowMode.FOLLOW_HEADING -> "Switch to north up"
                        FollowMode.FOLLOW_NORTH -> "Switch to heading up"
                    },
                    onClick = viewModel::onRecenterClicked,
                    active = follow != FollowMode.FREE,
                )
            }
        }

        // Status / prompts, above the MapLibre attribution in the bottom-left corner
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, end = 80.dp, bottom = 40.dp)
                .widthIn(max = 480.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            styleError?.let {
                Banner(Icons.Filled.ErrorOutline, VcColors.Negative, "Map couldn't load", "$it\nCheck your connection or the style URL in Settings.")
            }
            when {
                !permission.granted -> Banner(
                    Icons.Filled.MyLocation, VcColors.Warning,
                    "Location access needed",
                    "Visteon Connect uses your phone's GPS to show where you are.",
                    action = { GoldButton("Allow location", onClick = permission::request) },
                )
                !servicesOn -> Banner(
                    Icons.Filled.LocationDisabled, VcColors.Warning,
                    "Location is turned off",
                    "Turn on device location to see your position.",
                    action = {
                        GhostButton("Location settings", onClick = {
                            try {
                                context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                            } catch (_: ActivityNotFoundException) {
                            }
                        })
                    },
                )
                locationError != null -> Banner(Icons.Filled.ErrorOutline, VcColors.Negative, "Location unavailable", locationError!!)
                !navigating -> GpsChip(fix, units)
                else -> Unit
            }
            when {
                guidance.status == GuidanceStatus.ARRIVED ->
                    ArrivedCard(guidance.destinationName, onDone = viewModel::endTrip, modifier = Modifier.fillMaxWidth())
                navigating ->
                    TripPanel(guidance, onToggleMute = viewModel::toggleMute, onEnd = viewModel::endTrip, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Raw fix moved onto the route and aligned with it, when the vehicle is on the route. */
private fun snappedFix(g: GuidanceState): LocationFix? {
    val f = g.fix ?: return null
    val p = g.progress ?: return f
    if (g.status != GuidanceStatus.NAVIGATING || p.distanceFromRouteM > 30) return f
    return f.copy(
        latitude = p.snappedPoint.latitude,
        longitude = p.snappedPoint.longitude,
        bearingDeg = p.routeBearingDeg.toFloat(),
    )
}

@Composable
private fun MapButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    active: Boolean = false,
    iconRotation: Float = 0f,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (active) VcColors.Gold else VcColors.Charcoal.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, if (active) VcColors.Gold else VcColors.OutlineSoft),
        shadowElevation = 6.dp,
        modifier = Modifier.size(50.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = description,
                tint = if (active) VcColors.Black else VcColors.TextPrimary,
                modifier = Modifier.size(24.dp).rotate(iconRotation),
            )
        }
    }
}

@Composable
private fun GpsChip(fix: LocationFix?, units: DistanceUnit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = VcColors.Charcoal.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, VcColors.OutlineSoft),
        shadowElevation = 6.dp,
    ) {
        if (fix == null) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                PulsingDot(VcColors.Gold, pulsing = true)
                Spacer(Modifier.width(10.dp))
                Text("Waiting for GPSâ€¦", style = MaterialTheme.typography.bodyMedium, color = VcColors.TextSecondary)
            }
        } else {
            val now by produceState(SystemClock.elapsedRealtime()) {
                while (true) {
                    delay(1_000)
                    value = SystemClock.elapsedRealtime()
                }
            }
            val speed = Formatters.speed(fix.speedMps, units)
            val age = fix.ageMs(now)
            val stale = age > 15_000
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(speed.number, fontSize = 30.sp, color = VcColors.TextPrimary, style = MaterialTheme.typography.headlineMedium)
                    Text(speed.unit, style = MaterialTheme.typography.labelSmall, color = VcColors.TextMuted)
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PulsingDot(if (stale) VcColors.Warning else VcColors.Positive, pulsing = false, size = 8.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (stale) "Last fix ${Formatters.age(age)}" else fix.provider.uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (stale) VcColors.Warning else VcColors.Positive,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${Formatters.accuracy(fix.accuracyM, units)} Â· ${Formatters.cardinal(fix.bearingDeg)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = VcColors.TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun Banner(
    icon: ImageVector,
    tint: Color,
    title: String,
    message: String,
    action: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = VcColors.Charcoal.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.5f)),
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = tint)
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, color = VcColors.TextPrimary)
            }
            Spacer(Modifier.height(6.dp))
            Text(message, style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary)
            if (action != null) {
                Spacer(Modifier.height(12.dp))
                action()
            }
        }
    }
}

