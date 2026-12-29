package com.visteon.connect.data.trip

import com.visteon.connect.domain.model.TripState
import com.visteon.connect.domain.repository.TripRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Process-lifetime trip state. Phase 4 adds the guidance service that survives the UI. */
class InMemoryTripRepository : TripRepository {
    private val _state = MutableStateFlow(TripState())
    override val state: StateFlow<TripState> = _state.asStateFlow()

    override fun update(transform: (TripState) -> TripState) = _state.update(transform)

    override fun clear() {
        _state.value = TripState()
    }
}
