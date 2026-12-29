package com.visteon.connect.domain.validation

import com.visteon.connect.domain.model.AppSettings

enum class SettingsField {
    MAP_STYLE_URL,
    GEOCODER_BASE_URL,
    VALHALLA_BASE_URL,
    BLE_DEVICE_NAME,
    BLE_SERVICE_UUID,
    BLE_POSITION_UUID,
    BLE_NAVIGATION_UUID,
    BLE_ROUTE_UUID,
    BLE_TELEMETRY_UUID,
    BLE_CONTROL_UUID,
    BLE_UPDATE_INTERVAL,
}

data class SettingsError(val field: SettingsField, val message: String)

object SettingsValidator {
    private val uuidRegex =
        Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val urlRegex = Regex("^https?://[^\\s/?#]+(:\\d{1,5})?([/?#]\\S*)?$")

    /** Position/navigation must refresh well inside the Pi's 5 s freshness timeout. */
    val UPDATE_INTERVAL_RANGE = 500..2_000

    fun isValidUuid(value: String): Boolean = uuidRegex.matches(value.trim())

    fun isValidHttpUrl(value: String): Boolean = urlRegex.matches(value.trim())

    fun validate(settings: AppSettings): List<SettingsError> = buildList {
        fun url(field: SettingsField, value: String) {
            if (!isValidHttpUrl(value)) add(SettingsError(field, "Enter a valid http(s) URL"))
        }
        url(SettingsField.MAP_STYLE_URL, settings.map.styleUrl)
        url(SettingsField.GEOCODER_BASE_URL, settings.geocoder.baseUrl)
        url(SettingsField.VALHALLA_BASE_URL, settings.routing.valhallaBaseUrl)

        val ble = settings.ble
        val name = ble.deviceName.trim()
        if (name.isEmpty() || name.toByteArray().size > 29) {
            add(SettingsError(SettingsField.BLE_DEVICE_NAME, "Name must be 1–29 bytes"))
        }

        val uuids = listOf(
            SettingsField.BLE_SERVICE_UUID to ble.serviceUuid,
            SettingsField.BLE_POSITION_UUID to ble.positionUuid,
            SettingsField.BLE_NAVIGATION_UUID to ble.navigationUuid,
            SettingsField.BLE_ROUTE_UUID to ble.routeUuid,
            SettingsField.BLE_TELEMETRY_UUID to ble.telemetryUuid,
            SettingsField.BLE_CONTROL_UUID to ble.controlUuid,
        )
        val seen = HashSet<String>()
        for ((field, value) in uuids) {
            when {
                !isValidUuid(value) -> add(SettingsError(field, "Enter a 128-bit UUID (8-4-4-4-12 hex)"))
                !seen.add(value.trim().lowercase()) -> add(SettingsError(field, "Each UUID must be different"))
            }
        }

        if (ble.updateIntervalMs !in UPDATE_INTERVAL_RANGE) {
            add(SettingsError(SettingsField.BLE_UPDATE_INTERVAL, "Use ${UPDATE_INTERVAL_RANGE.first}–${UPDATE_INTERVAL_RANGE.last} ms (the cluster needs updates within 5 s)"))
        }
    }
}
