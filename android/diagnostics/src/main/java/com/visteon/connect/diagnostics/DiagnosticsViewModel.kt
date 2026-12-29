package com.visteon.connect.diagnostics

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.BleLogEntry
import com.visteon.connect.domain.repository.LocationRepository
import androidx.lifecycle.viewModelScope
import com.visteon.connect.core.permissions.AppPermissions
import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.model.ClusterConnectionState
import com.visteon.connect.domain.repository.ClusterRepository
import com.visteon.connect.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class DeviceSnapshot(
    val androidRelease: String,
    val sdkInt: Int,
    val device: String,
    val bleSupported: Boolean,
    val bluetoothEnabled: Boolean?,
    val gpsProviderEnabled: Boolean,
    val networkProviderEnabled: Boolean,
    val networkAvailable: Boolean,
    val networkValidated: Boolean,
    val permissions: List<Pair<String, Boolean>>,
    val lastFix: LocationFix?,
    val nowElapsedMs: Long,
    val takenAtMs: Long,
)

data class DiagnosticsUiState(
    val appVersion: String,
    val snapshot: DeviceSnapshot,
    val connection: ClusterConnectionState,
    val settings: AppSettings?,
)

/** Reads real device state on demand. Nothing here is simulated. */
class DiagnosticsViewModel(
    context: Context,
    private val appVersion: String,
    private val cluster: ClusterRepository,
    private val location: LocationRepository,
    settings: SettingsRepository,
) : ViewModel() {

    private val appContext = context.applicationContext
    private val snapshot = MutableStateFlow(capture())

    val state: StateFlow<DiagnosticsUiState> =
        combine(snapshot, cluster.connectionState, settings.settings) { snap, conn, s ->
            DiagnosticsUiState(appVersion, snap, conn, s)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            DiagnosticsUiState(appVersion, snapshot.value, cluster.connectionState.value, null),
        )

    /** Full BLE link log (last 200 entries). */
    val bleLog: StateFlow<List<BleLogEntry>> = cluster.log

    fun refresh() {
        cluster.refresh()
        snapshot.value = capture()
    }

    private fun capture(): DeviceSnapshot {
        val pm = appContext.packageManager
        val bt = appContext.getSystemService(BluetoothManager::class.java)?.adapter
        val lm = appContext.getSystemService(LocationManager::class.java)
        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }

        val permissionList = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            addAll(AppPermissions.bluetooth)
            addAll(AppPermissions.notifications)
        }.distinct()

        return DeviceSnapshot(
            androidRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            bleSupported = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
            bluetoothEnabled = bt?.let { runCatching { it.isEnabled }.getOrNull() },
            gpsProviderEnabled = lm?.let { runCatching { it.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) } ?: false,
            networkProviderEnabled = lm?.let { runCatching { it.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) } ?: false,
            networkAvailable = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            networkValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            permissions = permissionList.map { it.substringAfterLast('.') to AppPermissions.isGranted(appContext, it) },
            lastFix = location.lastKnown(),
            nowElapsedMs = SystemClock.elapsedRealtime(),
            takenAtMs = System.currentTimeMillis(),
        )
    }
}
