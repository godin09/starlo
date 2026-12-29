package com.visteon.connect.domain.model

/** Connection state of the phone ↔ cluster BLE link, derived from the real Bluetooth stack. */
sealed interface ClusterConnectionState {
    /** Device has no Bluetooth LE hardware. */
    data object Unsupported : ClusterConnectionState

    /** Required runtime permissions are not granted. */
    data object PermissionRequired : ClusterConnectionState

    /** Bluetooth adapter is switched off. */
    data object BluetoothOff : ClusterConnectionState

    /** Adapter ready, no cluster connected. */
    data object Disconnected : ClusterConnectionState

    data object Scanning : ClusterConnectionState

    data class Connecting(val deviceName: String?, val address: String) : ClusterConnectionState

    /**
     * Link lost (or app restarted with a remembered cluster); retrying.
     * [nextAttemptInMs] is null while waiting passively for the cluster to come back in range.
     */
    data class Reconnecting(
        val deviceName: String?,
        val address: String,
        val attempt: Int,
        val nextAttemptInMs: Long?,
    ) : ClusterConnectionState

    /** Connected; waiting for the user to confirm Bluetooth pairing (the Pi requires a bonded phone). */
    data class Pairing(val deviceName: String?, val address: String) : ClusterConnectionState

    data class Connected(
        val deviceName: String?,
        val address: String,
        /** Negotiated ATT MTU; each write is at most mtu - 3 bytes (12-byte header + payload). */
        val mtu: Int,
        val bonded: Boolean,
    ) : ClusterConnectionState

    data class Error(val message: String) : ClusterConnectionState
}

/** What the link to the Pi has delivered. Writes are transport-acknowledged only; the Pi has no app-level ACK. */
data class LinkStats(
    val positionsSent: Int = 0,
    val navigationsSent: Int = 0,
    val routesSent: Int = 0,
    val lastPositionAtMs: Long? = null,
    val lastNavigationAtMs: Long? = null,
    val lastRouteAtMs: Long? = null,
    /** Route currently being transferred or last completed. */
    val routeId: String? = null,
    val routeFragmentsSent: Int = 0,
    val routeFragmentsTotal: Int = 0,
    val payloadPerFragment: Int = 0,
    val writeFailures: Int = 0,
    /** The Pi answered "not authorized": the phone is not its allow-listed bonded phone (yet). */
    val authorizationDenied: Boolean = false,
    val lastError: String? = null,
)

/** A peripheral found while scanning. */
data class ClusterDevice(
    val address: String,
    val name: String?,
    val rssi: Int,
    /** True if it advertises the configured cluster service UUID. */
    val advertisesService: Boolean,
    val lastSeenMs: Long,
    val savedPairing: Boolean = false,
)

enum class BleLogDirection { OUT, IN, EVENT, ERROR }

data class BleLogEntry(val timeMs: Long, val direction: BleLogDirection, val text: String)
