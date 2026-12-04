package io.github.manihq.expenseagent.ui.settings

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.manihq.expenseagent.ExpenseAgentApp
import io.github.manihq.expenseagent.agent.ConversationStore
import io.github.manihq.expenseagent.data.settings.AppSettings
import io.github.manihq.expenseagent.data.settings.SettingsRepository
import io.github.manihq.expenseagent.domain.Money
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the Settings screen renders. [draft] holds unsaved edits to the text fields,
 * so they survive tab switches and configuration changes along with the ViewModel.
 */
@Immutable
data class SettingsUiState(
    val saved: AppSettings = AppSettings(),
    val draft: AppSettings = AppSettings(),
    val saving: Boolean = false,
    val dynamicColorAvailable: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
) {
    val hasChanges: Boolean get() = draft.apiKey != saved.apiKey || draft.baseUrl != saved.baseUrl ||
        draft.model != saved.model || draft.currency != saved.currency
    val currencyValid: Boolean get() = Money.isValidCurrency(draft.currency)
    val canSave: Boolean get() = hasChanges && currencyValid && !saving
}

/** One-shot UI events (snackbars); a Channel so each is delivered exactly once. */
sealed interface SettingsEvent {
    data object Saved : SettingsEvent
    data object ConversationCleared : SettingsEvent
}

class SettingsViewModel(
    private val repository: SettingsRepository,
    private val conversation: ConversationStore,
) : ViewModel() {

    /** Null means "no edits": the form mirrors the saved settings. */
    private val draft = MutableStateFlow<AppSettings?>(null)
    private val saving = MutableStateFlow(false)
    private val _events = Channel<SettingsEvent>(Channel.BUFFERED)
    val events: Flow<SettingsEvent> = _events.receiveAsFlow()

    val state: StateFlow<SettingsUiState> = combine(repository.settings, draft, saving) { saved, edits, busy ->
        SettingsUiState(saved = saved, draft = edits ?: saved, saving = busy)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState(repository.settings.value, repository.settings.value))

    private fun edit(transform: (AppSettings) -> AppSettings) = draft.update { transform(it ?: repository.settings.value) }

    fun onApiKeyChange(value: String) = edit { it.copy(apiKey = value) }
    fun onBaseUrlChange(value: String) = edit { it.copy(baseUrl = value) }
    fun onModelChange(value: String) = edit { it.copy(model = value) }
    fun onCurrencyChange(value: String) = edit { it.copy(currency = value.filter(Char::isLetter).uppercase().take(3)) }

    fun discardChanges() {
        draft.value = null
    }

    fun save() {
        val edits = draft.value ?: return
        if (!state.value.canSave) return
        viewModelScope.launch {
            saving.value = true
            try {
                // Toggles are saved instantly, so only take the text fields from the draft.
                repository.update {
                    it.copy(apiKey = edits.apiKey, baseUrl = edits.baseUrl, model = edits.model, currency = edits.currency)
                }
                draft.value = null
                _events.send(SettingsEvent.Saved)
            } finally {
                saving.value = false
            }
        }
    }

    fun setRequireUnlock(enabled: Boolean) {
        viewModelScope.launch { repository.update { it.copy(requireUnlock = enabled) } }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { repository.update { it.copy(dynamicColor = enabled) } }
    }

    fun clearConversation() {
        viewModelScope.launch {
            conversation.clear()
            _events.send(SettingsEvent.ConversationCleared)
        }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as ExpenseAgentApp).container
                SettingsViewModel(container.settings, container.conversation)
            }
        }
    }
}
