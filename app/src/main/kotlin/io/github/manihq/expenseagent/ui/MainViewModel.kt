package io.github.manihq.expenseagent.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.manihq.expenseagent.ExpenseAgentApp
import io.github.manihq.expenseagent.data.settings.AppSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Only the settings that affect the whole app shell (theme and lock). */
@Immutable
data class MainUiState(val requireUnlock: Boolean, val dynamicColor: Boolean)

/**
 * Activity-level state. Narrowing [AppSettings] to [MainUiState] with distinctUntilChanged
 * means typing an API key or currency in Settings never recomposes the theme or the lock gate.
 */
class MainViewModel(settings: StateFlow<AppSettings>) : ViewModel() {

    val state: StateFlow<MainUiState> = settings
        .map { it.toMainState() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), settings.value.toMainState())

    private fun AppSettings.toMainState() = MainUiState(requireUnlock = requireUnlock, dynamicColor = dynamicColor)

    companion object {
        val Factory = viewModelFactory {
            initializer {
                MainViewModel((this[APPLICATION_KEY] as ExpenseAgentApp).container.settings.settings)
            }
        }
    }
}
