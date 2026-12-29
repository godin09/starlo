package com.visteon.connect.settings

import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.model.GeocoderSettings
import com.visteon.connect.domain.model.MapSettings
import com.visteon.connect.domain.model.RoutingSettings
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.validation.SettingsField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSettings : SettingsRepository {
        override val defaults = AppSettings(
            MapSettings("https://tiles.example/style"),
            GeocoderSettings("https://photon.example"),
            RoutingSettings("https://valhalla.example"),
        )
        override val settings = MutableStateFlow(defaults)
        val saved = mutableListOf<AppSettings>()
        var resets = 0
        override suspend fun save(settings: AppSettings) {
            saved += settings
            this.settings.value = settings
        }
        override suspend fun resetToDefaults() {
            resets++
            settings.value = defaults
        }
    }

    @Test
    fun loadsCurrentSettings() = runTest(dispatcher) {
        val repo = FakeSettings()
        val vm = SettingsViewModel(repo)
        advanceUntilIdle()
        assertEquals(repo.defaults, vm.state.value.form)
        assertFalse(vm.state.value.dirty)
    }

    @Test
    fun invalidInputIsNotSaved() = runTest(dispatcher) {
        val repo = FakeSettings()
        val vm = SettingsViewModel(repo)
        advanceUntilIdle()
        vm.edit { it.copy(ble = it.ble.copy(serviceUuid = "not-a-uuid", updateIntervalMs = 50)) }
        vm.save()
        advanceUntilIdle()
        assertTrue(repo.saved.isEmpty())
        assertEquals(setOf(SettingsField.BLE_SERVICE_UUID, SettingsField.BLE_UPDATE_INTERVAL), vm.state.value.errors.keys)
        assertEquals("Fix the highlighted fields", vm.state.value.message)
    }

    @Test
    fun validInputIsSavedAndClearsDirtyFlag() = runTest(dispatcher) {
        val repo = FakeSettings()
        val vm = SettingsViewModel(repo)
        advanceUntilIdle()
        vm.edit { it.copy(routing = it.routing.copy(valhallaBaseUrl = "http://192.168.1.20:8002")) }
        assertTrue(vm.state.value.dirty)
        vm.save()
        advanceUntilIdle()
        assertEquals("http://192.168.1.20:8002", repo.saved.single().routing.valhallaBaseUrl)
        assertFalse(vm.state.value.dirty)
        assertTrue(vm.state.value.errors.isEmpty())
        assertEquals("Settings saved", vm.state.value.message)
    }

    @Test
    fun resetRestoresDefaults() = runTest(dispatcher) {
        val repo = FakeSettings()
        val vm = SettingsViewModel(repo)
        advanceUntilIdle()
        vm.edit { it.copy(guidance = it.guidance.copy(voiceEnabled = false)) }
        vm.resetToDefaults()
        advanceUntilIdle()
        assertEquals(1, repo.resets)
        assertEquals(repo.defaults, vm.state.value.form)
        assertEquals("Defaults restored", vm.state.value.message)
    }
}
