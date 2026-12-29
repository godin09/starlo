package com.visteon.connect.navigation.route

import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.GeocoderSettings
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.model.MapSettings
import com.visteon.connect.domain.model.Place
import com.visteon.connect.domain.model.Route
import com.visteon.connect.domain.model.RoutingSettings
import com.visteon.connect.domain.model.TripPhase
import com.visteon.connect.domain.model.TripState
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.RoutingRepository
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

/**
 * The cluster bridge sends `"active": false` when the active trip stops being ACTIVE, so nothing on the
 * planning screens may change the active trip except Start.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoutePlanningViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeTrip(s: TripState) : TripRepository {
        override val state = MutableStateFlow(s)
        override fun update(transform: (TripState) -> TripState) = state.update(transform)
        override fun clear() {
            state.value = TripState()
        }
    }

    private class FakeLocation : LocationRepository {
        override fun hasPermission() = false // planning fails with a message; it must still not touch the trip
        override val locationServicesEnabled: Flow<Boolean> = flowOf(true)
        override fun updates(profile: LocationProfile): Flow<LocationFix> = emptyFlow()
        override fun lastKnown(): LocationFix? = null
    }

    private class FakeRouting : RoutingRepository {
        override suspend fun route(origin: GeoPoint, originBearingDeg: Float?, destination: GeoPoint, alternates: Int): List<Route> = emptyList()
    }

    private class FakeSettings : SettingsRepository {
        override val defaults = AppSettings(MapSettings("https://m"), GeocoderSettings("https://g"), RoutingSettings("https://v"))
        override val settings = MutableStateFlow(defaults)
        override suspend fun save(settings: AppSettings) = Unit
        override suspend fun resetToDefaults() = Unit
    }

    private fun route(name: String) = Route(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.01)), 1000.0, 100.0, emptyList(), name)
    private val running = TripState(phase = TripPhase.ACTIVE, destination = Place("a", "Home", "", GeoPoint(1.0, 1.0)), routes = listOf(route("running")))
    private val draft = TripState(
        phase = TripPhase.PREVIEW, destination = Place("b", "Museum", "", GeoPoint(2.0, 2.0)), routes = listOf(route("x"), route("y")),
    )

    private fun vm(plan: FakeTrip, active: FakeTrip) = RoutePlanningViewModel(plan, active, FakeRouting(), FakeLocation(), FakeSettings())

    @Test
    fun backArrowDiscardsOnlyTheDraft() {
        val plan = FakeTrip(draft)
        val active = FakeTrip(running)
        vm(plan, active).cancel()
        assertEquals(TripState(), plan.state.value)
        assertSame(running, active.state.value)
    }

    @Test
    fun planningAndChoosingRoutesLeaveTheRunningTripAlone() {
        val plan = FakeTrip(draft)
        val active = FakeTrip(running)
        val vm = vm(plan, active)
        vm.selectRoute(1)
        vm.plan()
        assertSame(running, active.state.value)
        assertEquals(1, plan.state.value.selectedRoute)
    }

    @Test
    fun startMakesTheChosenRouteTheActiveTrip() {
        val plan = FakeTrip(draft)
        val active = FakeTrip(running)
        val vm = vm(plan, active)
        vm.selectRoute(1)
        vm.start()
        assertEquals(TripPhase.ACTIVE, active.state.value.phase)
        assertEquals("Museum", active.state.value.destination?.name)
        assertEquals("y", active.state.value.route?.summary)

        // Leaving the planning screen afterwards (the original bug) must not end the trip
        vm.cancel()
        assertEquals(TripPhase.ACTIVE, active.state.value.phase)
    }

    @Test
    fun startWithoutARouteDoesNothing() {
        val active = FakeTrip(running)
        vm(FakeTrip(TripState()), active).start()
        assertSame(running, active.state.value)
    }
}
