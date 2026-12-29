package com.visteon.connect.domain.validation

import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.model.BleSettings
import com.visteon.connect.domain.model.GeocoderSettings
import com.visteon.connect.domain.model.MapSettings
import com.visteon.connect.domain.model.RoutingSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsValidatorTest {

    private val valid = AppSettings(
        map = MapSettings("https://tiles.openfreemap.org/styles/liberty"),
        geocoder = GeocoderSettings("https://photon.komoot.io"),
        routing = RoutingSettings("http://192.168.1.20:8002"),
    )

    @Test
    fun defaultSettingsAreValid() {
        assertTrue(SettingsValidator.validate(valid).isEmpty())
    }

    @Test
    fun uuidValidation() {
        assertTrue(SettingsValidator.isValidUuid(BleSettings.DEFAULT.serviceUuid))
        assertTrue(SettingsValidator.isValidUuid(" 6E400001-B5A3-F393-E0A9-E50E24DCCA9E "))
        assertFalse(SettingsValidator.isValidUuid("6e400001"))
        assertFalse(SettingsValidator.isValidUuid("zzzzzzzz-b5a3-f393-e0a9-e50e24dcca9e"))
    }

    @Test
    fun urlValidation() {
        assertTrue(SettingsValidator.isValidHttpUrl("https://example.com/style.json?key=abc"))
        assertTrue(SettingsValidator.isValidHttpUrl("http://10.0.0.5:8002"))
        assertFalse(SettingsValidator.isValidHttpUrl("ftp://example.com"))
        assertFalse(SettingsValidator.isValidHttpUrl("example.com"))
        assertFalse(SettingsValidator.isValidHttpUrl("https://exa mple.com"))
    }

    @Test
    fun reportsEachInvalidField() {
        val broken = valid.copy(
            map = MapSettings("not a url"),
            ble = BleSettings.DEFAULT.copy(deviceName = " ", serviceUuid = "bad"),
        )
        val fields = SettingsValidator.validate(broken).map { it.field }.toSet()
        assertEquals(
            setOf(SettingsField.MAP_STYLE_URL, SettingsField.BLE_DEVICE_NAME, SettingsField.BLE_SERVICE_UUID),
            fields,
        )
    }

    @Test
    fun rejectsIdenticalCharacteristics() {
        val same = valid.copy(
            ble = BleSettings.DEFAULT.copy(routeUuid = BleSettings.DEFAULT.navigationUuid.uppercase()),
        )
        assertEquals(SettingsField.BLE_ROUTE_UUID, SettingsValidator.validate(same).single().field)
    }

    @Test
    fun defaultsAreThePiUuids() {
        val b = BleSettings.DEFAULT
        assertEquals("Visteon-Cluster", b.deviceName)
        assertEquals("7f510000-9b3d-4fa2-8c1e-6d5b02a10001", b.serviceUuid)
        assertEquals("7f510001-9b3d-4fa2-8c1e-6d5b02a10001", b.positionUuid)
        assertEquals("7f510002-9b3d-4fa2-8c1e-6d5b02a10001", b.navigationUuid)
        assertEquals("7f510003-9b3d-4fa2-8c1e-6d5b02a10001", b.routeUuid)
        assertEquals("7f510004-9b3d-4fa2-8c1e-6d5b02a10001", b.telemetryUuid)
        assertEquals("7f510005-9b3d-4fa2-8c1e-6d5b02a10001", b.controlUuid)
    }

    @Test
    fun updateIntervalMustBeatTheFiveSecondTimeout() {
        assertEquals(SettingsField.BLE_UPDATE_INTERVAL, SettingsValidator.validate(valid.copy(ble = BleSettings.DEFAULT.copy(updateIntervalMs = 5_000))).single().field)
        assertTrue(SettingsValidator.validate(valid.copy(ble = BleSettings.DEFAULT.copy(updateIntervalMs = 2_000))).isEmpty())
    }
}
