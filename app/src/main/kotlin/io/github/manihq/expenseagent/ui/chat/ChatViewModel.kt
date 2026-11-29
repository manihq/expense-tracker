package io.github.manihq.expenseagent.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.manihq.expenseagent.ExpenseAgentApp
import io.github.manihq.expenseagent.agent.AgentEvent
import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.ConversationStore
import io.github.manihq.expenseagent.agent.ExpenseAgent
import io.github.manihq.expenseagent.agent.Role
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val responding: Boolean = false,
    /** Name of the tool currently running, for the "Logging expense…" indicator. */
    val activeTool: String? = null,
    /** The last turn never finished (error or the app was killed); it can be re-run safely. */
    val canRetry: Boolean = false,
    val assistantMode: String = "",
)

class ChatViewModel(
    private val store: ConversationStore,
    private val agent: ExpenseAgent,
    assistantMode: Flow<String>,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {

    private val input = MutableStateFlow("")
    private val streaming = MutableStateFlow<ChatMessage?>(null)
    private val activeTool = MutableStateFlow<String?>(null)
    private var turn: Job? = null

    val state: StateFlow<ChatUiState> = combine(store.observe(), streaming, input, activeTool, assistantMode) { saved, live, text, tool, mode ->
        val messages = if (live == null) saved else saved.filterNot { it.id == live.id } + live
        ChatUiState(
            messages = messages,
            input = text,
            responding = live != null,
            activeTool = tool,
            canRetry = live == null && needsRetry(saved),
            assistantMode = mode,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState())

    fun onInputChange(text: String) {
        input.value = text
    }

    fun send(text: String = input.value) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || turn?.isActive == true) return
        input.value = ""
        turn = viewModelScope.launch {
            val history = store.observe().first().filter { it.complete }
            val user = ChatMessage(newId(), Role.USER, trimmed, now())
            store.save(user)
            runTurn(user, history)
        }
    }

    /** Re-runs the last unanswered turn. Tool calls are idempotent, so nothing is logged twice. */
    fun retry() {
        if (turn?.isActive == true) return
        turn = viewModelScope.launch {
            val saved = store.observe().first()
            val lastUser = saved.lastOrNull { it.role == Role.USER } ?: return@launch
            val history = saved.takeWhile { it.id != lastUser.id }.filter { it.complete }
            runTurn(lastUser, history)
        }
    }

    fun clearConversation() {
        turn?.cancel()
        viewModelScope.launch {
            streaming.value = null
            store.clear()
        }
    }

    private suspend fun runTurn(user: ChatMessage, history: List<ChatMessage>) {
        // Deterministic id: a retried turn replaces its failed reply instead of adding another.
        var reply = ChatMessage(id = "${user.id}:reply", role = Role.ASSISTANT, text = "", createdAt = now(), complete = false)
        streaming.value = reply
        try {
            agent.respond(turnId = user.id, history = history, userText = user.text).collect { event ->
                reply = when (event) {
                    is AgentEvent.TextDelta -> reply.copy(text = reply.text + event.text)
                    is AgentEvent.ToolStarted -> {
                        activeTool.value = event.name
                        reply
                    }
                    is AgentEvent.ToolFinished -> {
                        activeTool.value = null
                        reply.copy(outcomes = reply.outcomes + event.outcome)
                    }
                    is AgentEvent.Completed -> reply.copy(text = event.text, outcomes = event.outcomes, complete = true)
                    is AgentEvent.Failed -> reply.copy(
                        text = "Something went wrong: ${event.message}",
                        outcomes = event.outcomes,
                        complete = false,
                    )
                }
                streaming.value = reply
            }
            store.save(reply)
        } finally {
            streaming.value = null
            activeTool.value = null
        }
    }

    private fun needsRetry(saved: List<ChatMessage>): Boolean {
        val last = saved.lastOrNull() ?: return false
        return last.role == Role.USER || !last.complete
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as ExpenseAgentApp).container
                ChatViewModel(
                    store = container.conversation,
                    agent = container.agent,
                    assistantMode = container.settings.settings.map { if (it.modelConfigured) it.model else "On-device mode" },
                )
            }
        }
    }
}
