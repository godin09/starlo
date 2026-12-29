package com.visteon.connect.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.visteon.connect.data.BuildConfig
import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.model.BleSettings
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.GeocoderProvider
import com.visteon.connect.domain.model.GeocoderSettings
import com.visteon.connect.domain.model.GuidanceSettings
import com.visteon.connect.domain.model.MapSettings
import com.visteon.connect.domain.model.RoutingSettings
import com.visteon.connect.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "visteon_settings")

/**
 * Persists [AppSettings] in Jetpack DataStore. Any key never written falls back to [defaults],
 * so build-time configuration changes take effect for users who never edited that field.
 */
class DataStoreSettingsRepository(context: Context) : SettingsRepository {

    private val store = context.applicationContext.settingsStore

    override val defaults: AppSettings = AppSettings(
        map = MapSettings(BuildConfig.MAP_STYLE_URL, BuildConfig.MAP_API_KEY),
        geocoder = GeocoderSettings(BuildConfig.GEOCODER_BASE_URL, BuildConfig.GEOCODER_API_KEY),
        routing = RoutingSettings(BuildConfig.VALHALLA_BASE_URL, BuildConfig.VALHALLA_API_KEY),
        guidance = GuidanceSettings(),
        ble = BleSettings.DEFAULT,
    )

    override val settings: Flow<AppSettings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it.toSettings() }

    override suspend fun save(settings: AppSettings) {
        store.edit { p ->
            p[Keys.MAP_STYLE_URL] = settings.map.styleUrl.trim()
            p[Keys.MAP_API_KEY] = settings.map.apiKey.trim()
            p[Keys.GEOCODER_URL] = settings.geocoder.baseUrl.trim()
            p[Keys.GEOCODER_KEY] = settings.geocoder.apiKey.trim()
            p[Keys.GEOCODER_PROVIDER] = settings.geocoder.provider.name
            p[Keys.VALHALLA_URL] = settings.routing.valhallaBaseUrl.trim()
            p[Keys.VALHALLA_KEY] = settings.routing.apiKey.trim()
            p[Keys.COSTING] = settings.routing.costing
            p[Keys.VOICE] = settings.guidance.voiceEnabled
            p[Keys.UNITS] = settings.guidance.units.name
            p[Keys.BLE_NAME] = settings.ble.deviceName.trim()
            p[Keys.BLE_SERVICE] = settings.ble.serviceUuid.trim().lowercase()
            p[Keys.BLE_POSITION] = settings.ble.positionUuid.trim().lowercase()
            p[Keys.BLE_NAV] = settings.ble.navigationUuid.trim().lowercase()
            p[Keys.BLE_ROUTE] = settings.ble.routeUuid.trim().lowercase()
            p[Keys.BLE_TELEMETRY] = settings.ble.telemetryUuid.trim().lowercase()
            p[Keys.BLE_CONTROL] = settings.ble.controlUuid.trim().lowercase()
            p[Keys.BLE_MTU] = settings.ble.requestedMtu
            p[Keys.BLE_LIVE] = settings.ble.liveUpdates
            p[Keys.BLE_INTERVAL] = settings.ble.updateIntervalMs
        }
    }

    override suspend fun resetToDefaults() {
        store.edit { it.clear() }
    }

    private fun Preferences.toSettings(): AppSettings {
        val d = defaults
        return AppSettings(
            map = MapSettings(
                styleUrl = this[Keys.MAP_STYLE_URL] ?: d.map.styleUrl,
                apiKey = this[Keys.MAP_API_KEY] ?: d.map.apiKey,
            ),
            geocoder = GeocoderSettings(
                baseUrl = this[Keys.GEOCODER_URL] ?: d.geocoder.baseUrl,
                apiKey = this[Keys.GEOCODER_KEY] ?: d.geocoder.apiKey,
                provider = this[Keys.GEOCODER_PROVIDER]
                    ?.let { runCatching { GeocoderProvider.valueOf(it) }.getOrNull() }
                    ?: d.geocoder.provider,
            ),
            routing = RoutingSettings(
                valhallaBaseUrl = this[Keys.VALHALLA_URL] ?: d.routing.valhallaBaseUrl,
                apiKey = this[Keys.VALHALLA_KEY] ?: d.routing.apiKey,
                costing = this[Keys.COSTING] ?: d.routing.costing,
            ),
            guidance = GuidanceSettings(
                voiceEnabled = this[Keys.VOICE] ?: d.guidance.voiceEnabled,
                units = this[Keys.UNITS]
                    ?.let { runCatching { DistanceUnit.valueOf(it) }.getOrNull() }
                    ?: d.guidance.units,
            ),
            ble = BleSettings(
                deviceName = this[Keys.BLE_NAME] ?: d.ble.deviceName,
                serviceUuid = this[Keys.BLE_SERVICE] ?: d.ble.serviceUuid,
                positionUuid = this[Keys.BLE_POSITION] ?: d.ble.positionUuid,
                navigationUuid = this[Keys.BLE_NAV] ?: d.ble.navigationUuid,
                routeUuid = this[Keys.BLE_ROUTE] ?: d.ble.routeUuid,
                telemetryUuid = this[Keys.BLE_TELEMETRY] ?: d.ble.telemetryUuid,
                controlUuid = this[Keys.BLE_CONTROL] ?: d.ble.controlUuid,
                requestedMtu = this[Keys.BLE_MTU] ?: d.ble.requestedMtu,
                liveUpdates = this[Keys.BLE_LIVE] ?: d.ble.liveUpdates,
                updateIntervalMs = this[Keys.BLE_INTERVAL] ?: d.ble.updateIntervalMs,
            ),
        )
    }

    private object Keys {
        val MAP_STYLE_URL = stringPreferencesKey("map_style_url")
        val MAP_API_KEY = stringPreferencesKey("map_api_key")
        val GEOCODER_URL = stringPreferencesKey("geocoder_base_url")
        val GEOCODER_KEY = stringPreferencesKey("geocoder_api_key")
        val GEOCODER_PROVIDER = stringPreferencesKey("geocoder_provider")
        val VALHALLA_URL = stringPreferencesKey("valhalla_base_url")
        val VALHALLA_KEY = stringPreferencesKey("valhalla_api_key")
        val COSTING = stringPreferencesKey("routing_costing")
        val VOICE = booleanPreferencesKey("voice_enabled")
        val UNITS = stringPreferencesKey("distance_units")
        // "pi_" prefix: values saved for the earlier Nordic-UART protocol must not override the Pi defaults.
        val BLE_NAME = stringPreferencesKey("pi_ble_device_name")
        val BLE_SERVICE = stringPreferencesKey("pi_ble_service_uuid")
        val BLE_POSITION = stringPreferencesKey("pi_ble_position_uuid")
        val BLE_NAV = stringPreferencesKey("pi_ble_navigation_uuid")
        val BLE_ROUTE = stringPreferencesKey("pi_ble_route_uuid")
        val BLE_TELEMETRY = stringPreferencesKey("pi_ble_telemetry_uuid")
        val BLE_CONTROL = stringPreferencesKey("pi_ble_control_uuid")
        val BLE_MTU = intPreferencesKey("pi_ble_mtu")
        val BLE_LIVE = booleanPreferencesKey("pi_ble_live_updates")
        val BLE_INTERVAL = intPreferencesKey("pi_ble_update_interval_ms")
    }
}
