package com.visteon.connect.navigation.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.LocationProfile
import com.visteon.connect.domain.model.Place
import com.visteon.connect.domain.model.TripPhase
import com.visteon.connect.domain.repository.GeocodingRepository
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.RecentPlacesRepository
import com.visteon.connect.domain.repository.ServiceException
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface SearchResults {
    /** Query too short: show recents. */
    data object Idle : SearchResults
    data object Loading : SearchResults
    data class Found(val places: List<Place>) : SearchResults
    data class Failed(val message: String) : SearchResults
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchViewModel(
    private val geocoder: GeocodingRepository,
    private val recentsRepo: RecentPlacesRepository,
    /** Planning draft, not the active trip: searching must not interrupt navigation. */
    private val plan: TripRepository,
    location: LocationRepository,
    settings: SettingsRepository,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** Bumped by "retry" to re-run the same query. */
    private val retry = MutableStateFlow(0)

    val providerHost: StateFlow<String> = settings.settings
        .map { it.geocoder.baseUrl.substringAfter("://").substringBefore('/') }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    val units: StateFlow<DistanceUnit> = settings.settings
        .map { it.guidance.units }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DistanceUnit.METRIC)

    /** Low-power position, used to bias results and show distances. */
    val here: StateFlow<LocationFix?> =
        (if (location.hasPermission()) location.updates(LocationProfile.DASHBOARD).catch { } else emptyFlow())
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), location.lastKnown())

    val recents: StateFlow<List<Place>> = recentsRepo.recents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val results: StateFlow<SearchResults> =
        kotlinx.coroutines.flow.combine(_query.debounce(350).map { it.trim() }.distinctUntilChanged(), retry) { q, _ -> q }
            .flatMapLatest { q ->
                if (q.length < 2) {
                    flow { emit(SearchResults.Idle) }
                } else {
                    flow {
                        emit(SearchResults.Loading)
                        val near = here.value?.point
                        try {
                            emit(SearchResults.Found(geocoder.search(q, near)))
                        } catch (e: ServiceException) {
                            emit(SearchResults.Failed(e.message ?: "Search failed"))
                        }
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchResults.Idle)

    fun onQueryChange(value: String) {
        _query.value = value.take(200)
    }

    fun retry() {
        retry.value++
    }

    /** Remembers the choice and hands the destination to route planning. */
    fun onPlaceChosen(place: Place) {
        viewModelScope.launch { runCatching { recentsRepo.add(place) } }
        plan.update { it.copy(phase = TripPhase.PLANNING, destination = place, routes = emptyList(), selectedRoute = 0, error = null) }
    }

    fun clearRecents() {
        viewModelScope.launch { recentsRepo.clear() }
    }
}
