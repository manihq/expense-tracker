package io.github.manihq.expenseagent.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.manihq.expenseagent.ExpenseAgentApp
import io.github.manihq.expenseagent.agent.ConversationStore
import io.github.manihq.expenseagent.data.settings.AppSettings
import io.github.manihq.expenseagent.data.settings.SettingsRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val repository: SettingsRepository,
    private val conversation: ConversationStore,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repository.settings

    fun save(settings: AppSettings) {
        viewModelScope.launch { repository.update { settings } }
    }

    fun setRequireUnlock(enabled: Boolean) {
        viewModelScope.launch { repository.update { it.copy(requireUnlock = enabled) } }
    }

    fun clearConversation() {
        viewModelScope.launch { conversation.clear() }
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
