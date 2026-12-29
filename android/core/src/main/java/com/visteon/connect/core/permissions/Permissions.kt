package com.visteon.connect.core.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** Runtime permission sets, resolved for the running API level. */
object AppPermissions {
    val location: List<String> = listOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    /**
     * API 31+: BLUETOOTH_SCAN / BLUETOOTH_CONNECT (scan declared neverForLocation).
     * API 26–30: BLE scanning requires fine location.
     */
    val bluetooth: List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    val notifications: List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyList()
        }

    fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Location counts as granted if at least coarse is granted; others need every entry. */
    fun hasLocation(context: Context): Boolean = location.any { isGranted(context, it) }

    fun hasPreciseLocation(context: Context): Boolean = isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasBluetooth(context: Context): Boolean = bluetooth.all { isGranted(context, it) }
}

/** Remembered permission state that re-checks on resume (user may change it in system settings). */
class PermissionState internal constructor(granted: Boolean) {
    var granted by mutableStateOf(granted)
        internal set

    internal var launch: () -> Unit = {}

    fun request() = launch()
}

@Composable
fun rememberPermissionState(
    permissions: List<String>,
    check: (Context) -> Boolean,
    onResult: (Boolean) -> Unit = {},
): PermissionState {
    val context = LocalContext.current
    val state = remember(permissions) { PermissionState(check(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val ok = check(context)
        state.granted = ok
        onResult(ok)
    }
    state.launch = { launcher.launch(permissions.toTypedArray()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        state.granted = check(context)
    }
    return state
}
