package com.visteon.connect.domain.repository

import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.model.ClusterConnectionState
import com.visteon.connect.domain.model.LinkStats
import com.visteon.connect.domain.protocol.PiProtocol
import com.visteon.connect.domain.model.ClusterDevice
import com.visteon.connect.domain.model.BleLogEntry
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.Place
import com.visteon.connect.domain.model.Route
import com.visteon.connect.domain.model.TripState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface SettingsRepository {
    val settings: Flow<AppSettings>

    /** Built-in defaults (build config + protocol defaults). */
    val defaults: AppSettings

    suspend fun save(settings: AppSettings)

    suspend fun resetToDefaults()
}

interface LocationRepository {
    /** True if at least approximate location permission is granted. */
    fun hasPermission(): Boolean

    /** Emits whether system location services are on, and updates when the user toggles them. */
    val locationServicesEnabled: Flow<Boolean>

    /**
     * Cold stream of real fixes. Hardware updates start on collection and stop on cancellation,
     * so callers control battery use through their lifecycle. Emits the last known fix first if one exists.
     * Throws [SecurityException] downstream if permission is revoked.
     */
    fun updates(profile: LocationProfile): Flow<LocationFix>

    /** Most recent cached fix across providers, without powering up the GPS. */
    fun lastKnown(): LocationFix?
}

/** Thrown by network-backed repositories with a message suitable for the UI. */
class ServiceException(message: String, cause: Throwable? = null) : Exception(message, cause)

interface GeocodingRepository {
    /**
     * Forward search. [near] biases results towards the user's position when known.
     * Throws [ServiceException] on network or provider errors.
     */
    suspend fun search(query: String, near: GeoPoint?, limit: Int = 8): List<Place>
}

interface RoutingRepository {
    /** Primary route first, then up to [alternates] alternatives. Throws [ServiceException]. */
    suspend fun route(origin: GeoPoint, originBearingDeg: Float?, destination: GeoPoint, alternates: Int = 2): List<Route>
}

interface RecentPlacesRepository {
    val recents: Flow<List<Place>>

    suspend fun add(place: Place)

    suspend fun clear()
}

/** In-memory trip state for the app session; feature screens observe and update it. */
interface TripRepository {
    val state: StateFlow<TripState>

    fun update(transform: (TripState) -> TripState)

    fun clear()
}

/**
 * BLE link to the Raspberry Pi cluster (protocol v1, BLE_PROTOCOL.md).
 * Transport only: message content is built by PiClusterBridge.
 */
interface ClusterRepository {
    val connectionState: StateFlow<ClusterConnectionState>

    /**
     * True once connected, bonded, the five characteristics are found and the Pi has had a moment
     * to authorize the link. Goes false on disconnect; the Pi resets its state then, so senders must
     * resend the route and current state when it becomes true again.
     */
    val linkReady: StateFlow<Boolean>

    val linkStats: StateFlow<LinkStats>

    /**
     * Queues a type 1 (position) or type 2 (navigation) message. Replaces any unsent message of the
     * same type, so stale data is never queued. Sent ahead of route fragments. False if not ready.
     */
    fun sendRealtime(type: PiProtocol.MessageType, json: String): Boolean

    /** Queues type 3 route geometry, replacing any route transfer in progress. False if not ready. */
    fun sendRoute(routeId: String, json: String): Boolean

    /** Re-evaluate adapter and permission state (e.g. after a permission grant). */
    fun refresh()

    /** Devices seen during the current or last scan, strongest first. */
    val scanResults: StateFlow<List<ClusterDevice>>

    /** Scan for the configured cluster (name or service UUID) for a limited time. */
    fun startScan()

    fun stopScan()

    /** Connect to [address]; it becomes the remembered cluster for automatic reconnection. */
    fun connect(address: String)

    /** User-initiated disconnect: stops automatic reconnection until the next [connect]. */
    fun disconnect()

    /** Forget the remembered cluster. */
    fun forget()

    /** Address and name of the remembered cluster, if any. */
    val rememberedDevice: StateFlow<Pair<String, String?>?>

    /** Recent link activity for diagnostics, oldest first. */
    val log: StateFlow<List<BleLogEntry>>
}
