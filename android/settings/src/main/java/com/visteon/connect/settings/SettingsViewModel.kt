package com.visteon.connect.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.visteon.connect.domain.model.AppSettings
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.validation.SettingsField
import com.visteon.connect.domain.validation.SettingsValidator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val form: AppSettings? = null,
    val errors: Map<SettingsField, String> = emptyMap(),
    val dirty: Boolean = false,
    val message: String? = null,
)

class SettingsViewModel(private val repository: SettingsRepository) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val current = repository.settings.first()
        _state.value = SettingsUiState(form = current)
    }

    fun edit(transform: (AppSettings) -> AppSettings) {
        _state.update { s ->
            val form = s.form ?: return@update s
            s.copy(form = transform(form), dirty = true, message = null)
        }
    }

    fun save() {
        val form = _state.value.form ?: return
        val errors = SettingsValidator.validate(form).associate { it.field to it.message }
        if (errors.isNotEmpty()) {
            _state.update { it.copy(errors = errors, message = "Fix the highlighted fields") }
            return
        }
        viewModelScope.launch {
            runCatching { repository.save(form) }
                .onSuccess { _state.update { it.copy(errors = emptyMap(), dirty = false, message = "Settings saved") } }
                .onFailure { e -> _state.update { it.copy(message = "Could not save: ${e.message}") } }
        }
    }

    fun resetToDefaults() {
        viewModelScope.launch {
            runCatching { repository.resetToDefaults() }
                .onSuccess {
                    _state.value = SettingsUiState(form = repository.settings.first(), message = "Defaults restored")
                }
                .onFailure { e -> _state.update { it.copy(message = "Could not reset: ${e.message}") } }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }
}
