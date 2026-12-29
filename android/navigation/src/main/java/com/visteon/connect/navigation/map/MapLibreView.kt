package com.visteon.connect.navigation.map

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.domain.model.LocationFix
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/** Imperative handle for map buttons (zoom, compass) living outside the AndroidView. */
@Stable
class MapController {
    internal var map: MapLibreMap? = null

    /** Current camera bearing, updated while the camera moves (drives the compass button). */
    var bearing by mutableDoubleStateOf(0.0)
        internal set

    var ready by mutableStateOf(false)
        internal set

    fun zoomIn() {
        map?.animateCamera(CameraUpdateFactory.zoomIn())
    }

    fun zoomOut() {
        map?.animateCamera(CameraUpdateFactory.zoomOut())
    }

    fun resetNorth() {
        map?.animateCamera(CameraUpdateFactory.bearingTo(0.0))
    }
}

/**
 * MapLibre Native map hosted in Compose.
 *
 * - Forwards the host lifecycle to [MapView] so rendering and tile loading stop in the background.
 * - Uses the app's own [LocationFix] stream for the location puck
 *   (MapLibre's internal location engine is disabled, so there is exactly one GPS consumer).
 */
@Composable
fun MapLibreView(
    styleUrl: String,
    fix: LocationFix?,
    showLocation: Boolean,
    followMode: FollowMode,
    controller: MapController,
    initialCamera: CameraSnapshot?,
    onUserPanned: () -> Unit,
    onCameraIdle: (CameraSnapshot) -> Unit,
    onStyleLoaded: () -> Unit,
    onStyleFailed: (String) -> Unit,
    modifier: Modifier = Modifier,
    route: RouteOverlay? = null,
    fitTo: CameraFit? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val mapView = remember {
        MapLibre.getInstance(context.applicationContext)
        // Dark placeholder until the style arrives (MapLibre's default is cream).
        val options = MapLibreMapOptions.createFromAttributes(context).foregroundLoadColor(VcColors.Black.toArgb())
        MapView(context, options).apply { onCreate(null) }
    }
    MapLifecycle(mapView)

    val currentOnUserPanned by rememberUpdatedState(onUserPanned)
    val currentOnIdle by rememberUpdatedState(onCameraIdle)
    val currentOnStyleLoaded by rememberUpdatedState(onStyleLoaded)
    val currentOnStyleFailed by rememberUpdatedState(onStyleFailed)
    var loadedStyleUrl by remember { mutableStateOf<String?>(null) }
    var locationActivated by remember { mutableStateOf(false) }

    // One-time map setup.
    LaunchedEffect(mapView) {
        mapView.addOnDidFailLoadingMapListener { msg -> currentOnStyleFailed(msg ?: "Map failed to load") }
        mapView.getMapAsync { map ->
            controller.map = map
            map.uiSettings.apply {
                isCompassEnabled = false // custom compass button in Compose
                isLogoEnabled = true
                isAttributionEnabled = true // required by OpenStreetMap / tile licences
                setAttributionTintColor(VcColors.TextSecondary.toArgb())
                isRotateGesturesEnabled = true
                isZoomGesturesEnabled = true
                isTiltGesturesEnabled = true
            }
            initialCamera?.let { c ->
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(c.lat, c.lon)).zoom(c.zoom).bearing(c.bearing).tilt(c.tilt).build()
            } ?: fix?.let { f ->
                map.cameraPosition = CameraPosition.Builder().target(LatLng(f.latitude, f.longitude)).zoom(15.0).build()
            }
            map.addOnCameraMoveListener { controller.bearing = map.cameraPosition.bearing }
            map.addOnCameraIdleListener {
                val p = map.cameraPosition
                controller.bearing = p.bearing
                p.target?.let { t -> currentOnIdle(CameraSnapshot(t.latitude, t.longitude, p.zoom, p.bearing, p.tilt)) }
            }
            controller.ready = true
        }
    }

    // (Re)load the style whenever the configured URL changes.
    LaunchedEffect(controller.ready, styleUrl) {
        val map = controller.map ?: return@LaunchedEffect
        if (loadedStyleUrl == styleUrl) return@LaunchedEffect
        locationActivated = false
        map.setStyle(Style.Builder().fromUri(styleUrl)) { style ->
            DarkMapContrast.apply(style, styleUrl)
            loadedStyleUrl = styleUrl
            currentOnStyleLoaded()
            if (showLocation) locationActivated = activateLocation(context, map, style, currentOnUserPanned)
        }
    }

    // Activate the puck once permission arrives after the style is already loaded.
    LaunchedEffect(showLocation, loadedStyleUrl) {
        val map = controller.map ?: return@LaunchedEffect
        val style = map.style ?: return@LaunchedEffect
        if (showLocation && !locationActivated && style.isFullyLoaded) {
            locationActivated = activateLocation(context, map, style, currentOnUserPanned)
        }
    }

    // Route lines and destination marker; re-applied after every style (re)load.
    LaunchedEffect(route, loadedStyleUrl) {
        val style = controller.map?.style ?: return@LaunchedEffect
        if (!style.isFullyLoaded) return@LaunchedEffect
        RouteLayers.apply(style, route)
    }

    // Fit the camera to a set of points (route preview). Keyed so the same fit isn't repeated on recomposition.
    LaunchedEffect(fitTo?.key, controller.ready) {
        val map = controller.map ?: return@LaunchedEffect
        val fit = fitTo ?: return@LaunchedEffect
        val pts = fit.points
        if (pts.isEmpty()) return@LaunchedEffect
        val update = if (pts.size == 1) {
            CameraUpdateFactory.newLatLngZoom(LatLng(pts[0].latitude, pts[0].longitude), 15.0)
        } else {
            val b = LatLngBounds.Builder().apply { pts.forEach { include(LatLng(it.latitude, it.longitude)) } }.build()
            with(density) {
                CameraUpdateFactory.newLatLngBounds(
                    b,
                    fit.paddingSide.roundToPx(), fit.paddingTop.roundToPx(),
                    fit.paddingSide.roundToPx(), fit.paddingBottom.roundToPx(),
                )
            }
        }
        map.animateCamera(update, 900)
    }

    // Push each real fix into the location component.
    LaunchedEffect(fix, locationActivated) {
        val map = controller.map ?: return@LaunchedEffect
        if (fix != null && locationActivated) map.locationComponent.forceLocationUpdate(fix.toAndroidLocation())
    }

    // Apply follow mode, and again once the first fix exists: without a location MapLibre drops the zoom
    // part of the request and the map would stay on the whole world. (Runs after the fix is pushed above.)
    val hasFix = fix != null
    LaunchedEffect(followMode, locationActivated, hasFix) {
        val map = controller.map ?: return@LaunchedEffect
        if (!locationActivated || !hasFix) return@LaunchedEffect
        val lc = map.locationComponent
        when (followMode) {
            FollowMode.FREE -> lc.cameraMode = CameraMode.NONE
            FollowMode.FOLLOW_HEADING -> {
                lc.setCameraMode(CameraMode.TRACKING_GPS, 750L, 16.5, null, 45.0, null)
            }
            FollowMode.FOLLOW_NORTH -> {
                lc.setCameraMode(CameraMode.TRACKING_GPS_NORTH, 750L, 16.0, 0.0, 0.0, null)
            }
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

@SuppressLint("MissingPermission") // only called when the screen has confirmed location permission
private fun activateLocation(context: Context, map: MapLibreMap, style: Style, onUserPanned: () -> Unit): Boolean {
    val options = LocationComponentOptions.builder(context)
        // No foreground/background tint: a flat tint paints over the arrow and leaves a plain blob.
        .bearingTintColor(VcColors.Gold.toArgb())
        .accuracyColor(VcColors.Gold.toArgb())
        .accuracyAlpha(0.12f)
        .pulseEnabled(true)
        .pulseColor(VcColors.Gold.toArgb())
        .build()
    val activation = LocationComponentActivationOptions.builder(context, style)
        .locationComponentOptions(options)
        .useDefaultLocationEngine(false)
        .build()
    return try {
        map.locationComponent.apply {
            activateLocationComponent(activation)
            isLocationComponentEnabled = true
            renderMode = RenderMode.GPS
            addOnCameraTrackingChangedListener(object : OnCameraTrackingChangedListener {
                override fun onCameraTrackingDismissed() = onUserPanned()
                override fun onCameraTrackingChanged(currentMode: Int) = Unit
            })
        }
        true
    } catch (e: SecurityException) {
        false
    }
}

private fun LocationFix.toAndroidLocation(): Location = Location(provider).also { l ->
    l.latitude = latitude
    l.longitude = longitude
    accuracyM?.let { l.accuracy = it }
    speedMps?.let { l.speed = it }
    bearingDeg?.let { l.bearing = it }
    altitudeM?.let { l.altitude = it }
    l.time = timeEpochMs
    l.elapsedRealtimeNanos = if (elapsedRealtimeMs > 0) elapsedRealtimeMs * 1_000_000 else SystemClock.elapsedRealtimeNanos()
}

/** Mirrors the host lifecycle into the MapView and destroys it when it leaves composition. */
@Composable
private fun MapLifecycle(mapView: MapView) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Destroy only when the view itself leaves composition. The lifecycle owner can change while the
    // view stays on screen (navigation restoring a saved entry); destroying then leaves a black map.
    // Declared first so it is disposed last, after pause/stop below.
    DisposableEffect(mapView) {
        onDispose { mapView.onDestroy() }
    }
    DisposableEffect(lifecycle, mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { mapView.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { mapView.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer) // replays ON_START / ON_RESUME if already in those states
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
        }
    }
}
