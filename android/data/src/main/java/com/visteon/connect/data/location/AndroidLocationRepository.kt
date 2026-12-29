package com.visteon.connect.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.repository.LocationRepository
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Real device location through the platform [LocationManager].
 *
 * Uses the platform fused provider where available (API 31+), otherwise GPS and network
 * together with [BetterFixFilter]. Google Play services aren't required, so this also works on
 * AOSP-based head units. Updates run only while a collector is active.
 */
class AndroidLocationRepository(context: Context) : LocationRepository {

    private val appContext = context.applicationContext
    private val lm: LocationManager = appContext.getSystemService(LocationManager::class.java)
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)

    override fun hasPermission(): Boolean = hasFine() || hasCoarse()

    private fun hasFine() = granted(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun hasCoarse() = granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun granted(p: String) = ContextCompat.checkSelfPermission(appContext, p) == PackageManager.PERMISSION_GRANTED

    override val locationServicesEnabled: Flow<Boolean> = callbackFlow {
        trySend(LocationManagerCompat.isLocationEnabled(lm))
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                trySend(LocationManagerCompat.isLocationEnabled(lm))
            }
        }
        val filter = IntentFilter().apply {
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { appContext.unregisterReceiver(receiver) }
    }.distinctUntilChanged()

    @SuppressLint("MissingPermission") // checked via hasPermission() at collection start
    override fun updates(profile: LocationProfile): Flow<LocationFix> = callbackFlow {
        if (!hasPermission()) throw SecurityException("Location permission not granted")

        val filter = BetterFixFilter()
        lastKnown()?.let { fix ->
            filter.accept(fix.elapsedRealtimeMs, fix.accuracyM, fix.provider)
            trySend(fix)
        }

        val request = LocationRequestCompat.Builder(profile.intervalMs)
            .setMinUpdateIntervalMillis(profile.intervalMs / 2)
            .setMinUpdateDistanceMeters(profile.minDistanceM)
            .setQuality(
                if (profile.highAccuracy) LocationRequestCompat.QUALITY_HIGH_ACCURACY
                else LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY,
            )
            .build()

        val listener = LocationListenerCompat { loc ->
            val fix = loc.toFix()
            if (filter.accept(fix.elapsedRealtimeMs, fix.accuracyM, fix.provider)) trySend(fix)
        }

        val providers = providersFor(profile)
        if (providers.isEmpty()) {
            close(IllegalStateException("No location provider available on this device"))
        } else {
            providers.forEach { provider ->
                LocationManagerCompat.requestLocationUpdates(lm, provider, request, mainExecutor, listener)
            }
        }
        awaitClose { LocationManagerCompat.removeUpdates(lm, listener) }
    }.conflate()

    @SuppressLint("MissingPermission") // checked via hasPermission()
    override fun lastKnown(): LocationFix? {
        if (!hasPermission()) return null
        return try {
            lm.getProviders(true)
                .mapNotNull { lm.getLastKnownLocation(it) }
                .maxByOrNull { it.elapsedRealtimeNanos }
                ?.toFix()
        } catch (e: SecurityException) {
            null
        }
    }

    /**
     * Providers to listen to. A provider that exists can still be disabled (for example the
     * platform fused provider when Google location services are off), and enablement can change
     * while we are listening, so the raw GPS provider is always included for high-accuracy
     * profiles. When the fused provider is already driving the GNSS chip, an extra GPS
     * listener adds almost no power cost. [BetterFixFilter] merges the streams.
     */
    private fun providersFor(profile: LocationProfile): List<String> {
        val all = lm.allProviders.toSet()
        val hasFused = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && LocationManager.FUSED_PROVIDER in all
        return buildList {
            if (hasFused) add(LocationManager.FUSED_PROVIDER)
            val wantGps = profile.highAccuracy || !hasFused && LocationManager.NETWORK_PROVIDER !in all
            if (wantGps && hasFine() && LocationManager.GPS_PROVIDER in all) add(LocationManager.GPS_PROVIDER)
            if (!profile.highAccuracy && LocationManager.NETWORK_PROVIDER in all) add(LocationManager.NETWORK_PROVIDER)
            if (profile.highAccuracy && !hasFused && LocationManager.NETWORK_PROVIDER in all) add(LocationManager.NETWORK_PROVIDER)
        }
    }
}

internal fun Location.toFix() = LocationFix(
    latitude = latitude,
    longitude = longitude,
    accuracyM = if (hasAccuracy()) accuracy else null,
    speedMps = if (hasSpeed()) speed else null,
    bearingDeg = if (hasBearing()) bearing else null,
    altitudeM = if (hasAltitude()) altitude else null,
    provider = provider ?: "unknown",
    timeEpochMs = time,
    elapsedRealtimeMs = elapsedRealtimeNanos / 1_000_000,
)
