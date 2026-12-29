package com.visteon.connect.navigation.search

import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.GeocoderSettings
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.model.MapSettings
import com.visteon.connect.domain.model.Place
import com.visteon.connect.domain.model.RoutingSettings
import com.visteon.connect.domain.model.TripPhase
import com.visteon.connect.domain.model.TripState
import com.visteon.connect.domain.repository.GeocodingRepository
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.RecentPlacesRepository
import com.visteon.connect.domain.repository.ServiceException
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val dam = Place("osm:N:1", "Dam Square", "Amsterdam", GeoPoint(52.373, 4.893), "square")
    private val here = LocationFix(52.379, 4.900, 10f, 0f, null, null, "fused", 0, 0)

    private class FakeGeocoder : GeocodingRepository {
        val queries = mutableListOf<Pair<String, GeoPoint?>>()
        var result: Result<List<Place>> = Result.success(emptyList())
        override suspend fun search(query: String, near: GeoPoint?, limit: Int): List<Place> {
            queries += query to near
            return result.getOrThrow()
        }
    }

    private class FakeRecents : RecentPlacesRepository {
        override val recents = MutableStateFlow<List<Place>>(emptyList())
        override suspend fun add(place: Place) = recents.update { listOf(place) + it }
        override suspend fun clear() {
            recents.value = emptyList()
        }
    }

    private class FakeTrip : TripRepository {
        override val state = MutableStateFlow(TripState())
        override fun update(transform: (TripState) -> TripState) = state.update(transform)
        override fun clear() {
            state.value = TripState()
        }
    }

    private inner class FakeLocation : LocationRepository {
        override fun hasPermission() = false // no live updates; lastKnown seeds the position
        override val locationServicesEnabled: Flow<Boolean> = flowOf(true)
        override fun updates(profile: LocationProfile): Flow<LocationFix> = emptyFlow()
        override fun lastKnown(): LocationFix = here
    }

    private class FakeSettings : SettingsRepository {
        override val defaults = AppSettings(MapSettings("https://m"), GeocoderSettings("https://photon.example/"), RoutingSettings("https://v"))
        override val settings = MutableStateFlow(defaults)
        override suspend fun save(settings: AppSettings) = Unit
        override suspend fun resetToDefaults() = Unit
    }

    private class Env(val vm: SearchViewModel, val geocoder: FakeGeocoder, val recents: FakeRecents, val trip: FakeTrip)

    private fun TestScope.env(): Env {
        val geocoder = FakeGeocoder()
        val recents = FakeRecents()
        val trip = FakeTrip()
        val vm = SearchViewModel(geocoder, recents, trip, FakeLocation(), FakeSettings())
        backgroundScope.launch(dispatcher) { vm.results.collect {} }
        backgroundScope.launch(dispatcher) { vm.here.collect {} }
        runCurrent()
        return Env(vm, geocoder, recents, trip)
    }

    @Test
    fun shortQueriesStayIdle() = runTest(dispatcher) {
        val e = env()
        e.vm.onQueryChange("D")
        advanceUntilIdle()
        assertEquals(SearchResults.Idle, e.vm.results.value)
        assertTrue(e.geocoder.queries.isEmpty())
    }

    @Test
    fun debouncesTypingAndBiasesTowardsUser() = runTest(dispatcher) {
        val e = env()
        e.geocoder.result = Result.success(listOf(dam))
        e.vm.onQueryChange("Da"); advanceTimeBy(100)
        e.vm.onQueryChange("Dam"); advanceTimeBy(100)
        e.vm.onQueryChange("Dam Sq"); advanceTimeBy(349); runCurrent()
        assertTrue("no request before the debounce elapses", e.geocoder.queries.isEmpty())
        advanceTimeBy(2); runCurrent()
        assertEquals(listOf("Dam Sq" to GeoPoint(52.379, 4.900)), e.geocoder.queries)
        assertEquals(SearchResults.Found(listOf(dam)), e.vm.results.value)
    }

    @Test
    fun failureIsShownAndRetryRepeatsTheQuery() = runTest(dispatcher) {
        val e = env()
        e.geocoder.result = Result.failure(ServiceException("Geocoder timed out"))
        e.vm.onQueryChange("Dam")
        advanceUntilIdle()
        assertEquals(SearchResults.Failed("Geocoder timed out"), e.vm.results.value)

        e.geocoder.result = Result.success(listOf(dam))
        e.vm.retry()
        advanceUntilIdle()
        assertEquals(2, e.geocoder.queries.size)
        assertEquals(SearchResults.Found(listOf(dam)), e.vm.results.value)
    }

    @Test
    fun choosingAPlaceStartsPlanningAndRemembersIt() = runTest(dispatcher) {
        val e = env()
        e.trip.state.value = TripState(phase = TripPhase.ACTIVE, error = "old")
        e.vm.onPlaceChosen(dam)
        advanceUntilIdle()
        val t = e.trip.state.value
        assertEquals(TripPhase.PLANNING, t.phase)
        assertEquals(dam, t.destination)
        assertTrue(t.routes.isEmpty())
        assertEquals(null, t.error)
        assertEquals(listOf(dam), e.recents.recents.value)
    }

    @Test
    fun providerHostIsShownWithoutScheme() = runTest(dispatcher) {
        val e = env()
        backgroundScope.launch(dispatcher) { e.vm.providerHost.collect {} }
        advanceUntilIdle()
        assertEquals("photon.example", e.vm.providerHost.value)
    }
}
