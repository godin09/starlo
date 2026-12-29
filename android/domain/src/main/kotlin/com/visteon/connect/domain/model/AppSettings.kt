package com.visteon.connect.domain.model

/** All user-configurable settings. Defaults for endpoints come from the build (see MAP_CONFIGURATION.md). */
data class AppSettings(
    val map: MapSettings,
    val geocoder: GeocoderSettings,
    val routing: RoutingSettings,
    val guidance: GuidanceSettings = GuidanceSettings(),
    val ble: BleSettings = BleSettings.DEFAULT,
)

data class MapSettings(
    val styleUrl: String,
    val apiKey: String = "",
)

data class GeocoderSettings(
    val baseUrl: String,
    val apiKey: String = "",
    val provider: GeocoderProvider = GeocoderProvider.PHOTON,
)

/** Response format of the configured geocoder. Both are open source and can be self-hosted. */
enum class GeocoderProvider { PHOTON, NOMINATIM }

data class RoutingSettings(
    val valhallaBaseUrl: String,
    val apiKey: String = "",
    val costing: String = "auto",
)

data class GuidanceSettings(
    val voiceEnabled: Boolean = true,
    val units: DistanceUnit = DistanceUnit.METRIC,
)

enum class DistanceUnit { METRIC, IMPERIAL }

/**
 * BLE identifiers for the Raspberry Pi cluster. Kept configurable until the
 * protocol is finalised; defaults documented in BLE_PROTOCOL.md.
 */
data class BleSettings(
    val deviceName: String,
    val serviceUuid: String,
    /** Type 1 position (write). */
    val positionUuid: String,
    /** Type 2 navigation (write). */
    val navigationUuid: String,
    /** Type 3 route geometry (write). */
    val routeUuid: String,
    /** Type 4, reserved on the Pi: discovered but not required. */
    val telemetryUuid: String,
    /** Type 5, reserved on the Pi: discovered but not required. */
    val controlUuid: String,
    val requestedMtu: Int = 247,
    /** Stream position, navigation and route geometry to the cluster. */
    val liveUpdates: Boolean = true,
    /** Position and navigation refresh period; the Pi marks data stale after 5 s. */
    val updateIntervalMs: Int = 1_000,
) {
    companion object {
        private const val SUFFIX = "-9b3d-4fa2-8c1e-6d5b02a10001"

        /** Raspberry Pi cluster protocol v1 (Pi C++ backend, BLE_PROTOCOL.md). */
        val DEFAULT = BleSettings(
            deviceName = "Visteon-Cluster",
            serviceUuid = "7f510000$SUFFIX",
            positionUuid = "7f510001$SUFFIX",
            navigationUuid = "7f510002$SUFFIX",
            routeUuid = "7f510003$SUFFIX",
            telemetryUuid = "7f510004$SUFFIX",
            controlUuid = "7f510005$SUFFIX",
        )
    }
}
