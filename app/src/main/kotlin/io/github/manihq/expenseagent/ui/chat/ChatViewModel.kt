package io.github.manihq.expenseagent.ui.chat

import androidx.compose.runtime.Immutable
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
import io.github.manihq.expenseagent.core.AppDispatchers
import io.github.manihq.expenseagent.core.DefaultAppDispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID

@Immutable
data class ChatUiState(
    val messages: List<ChatMessageUi> = emptyList(),
    val input: String = "",
    val responding: Boolean = false,
    /** Name of the tool currently running, for the "Logging expense…" indicator. */
    val activeTool: String? = null,
    /** The last turn never finished (error or the app was killed); it can be re-run safely. */
    val canRetry: Boolean = false,
    val assistantMode: String = "",
)

/** Saved history already mapped to UI models (done once per database change, on Default). */
private class SavedConversation(val messages: List<ChatMessageUi>, val needsRetry: Boolean)

/**
 * Drives the chat tab.
 *
 * Threading:
 * - Persisted history is mapped to [ChatMessageUi] on [AppDispatchers.default], once per
 *   database emission, not once per streamed token.
 * - The agent turn runs on Default inside [ExpenseAgent]; its events are collected here on
 *   the main thread, where only cheap string appends happen per token.
 * - Outcome cards (currency/date formatting) are mapped on Default when a tool finishes.
 * - Room writes hop to IO inside the store.
 */
class ChatViewModel(
    private val store: ConversationStore,
    private val agent: ExpenseAgent,
    assistantMode: Flow<String>,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    private val input = MutableStateFlow("")
    private val streaming = MutableStateFlow<ChatMessageUi?>(null)
    private val activeTool = MutableStateFlow<String?>(null)
    private var turn: Job? = null

    private val saved: Flow<SavedConversation> = store.observe()
        .map { list -> SavedConversation(list.map { ChatUiMapper.message(it, today()) }, needsRetry(list)) }
        .flowOn(dispatchers.default)

    val state: StateFlow<ChatUiState> = combine(
        saved,
        streaming,
        input,
        activeTool,
        assistantMode.distinctUntilChanged(),
    ) { history, live, text, tool, mode ->
        val messages = if (live == null) history.messages else history.messages.filterNot { it.id == live.id } + live
        ChatUiState(
            messages = messages,
            input = text,
            responding = live != null,
            activeTool = tool,
            canRetry = live == null && history.needsRetry,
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

    /** Runs on the main thread: it only appends text and publishes state. */
    private suspend fun runTurn(user: ChatMessage, history: List<ChatMessage>) {
        // Deterministic id: a retried turn replaces its failed reply instead of adding another.
        var reply = ChatMessage(id = "${user.id}:reply", role = Role.ASSISTANT, text = "", createdAt = now(), complete = false)
        var outcomesUi = emptyList<OutcomeUi>()
        fun publish() {
            streaming.value = ChatMessageUi(reply.id, reply.role, reply.text, reply.complete, streaming = !reply.complete, outcomes = outcomesUi)
        }
        suspend fun remapOutcomes() {
            val current = reply
            outcomesUi = withContext(dispatchers.default) { ChatUiMapper.outcomes(current.id, current.outcomes, today()) }
        }

        publish()
        try {
            agent.respond(turnId = user.id, history = history, userText = user.text).collect { event ->
                when (event) {
                    is AgentEvent.TextDelta -> reply = reply.copy(text = reply.text + event.text)
                    is AgentEvent.ToolStarted -> activeTool.value = event.name
                    is AgentEvent.ToolFinished -> {
                        activeTool.value = null
                        reply = reply.copy(outcomes = reply.outcomes + event.outcome)
                        remapOutcomes()
                    }
                    is AgentEvent.Completed -> {
                        reply = reply.copy(text = event.text, outcomes = event.outcomes, complete = true)
                        remapOutcomes()
                    }
                    is AgentEvent.Failed -> {
                        reply = reply.copy(text = "Something went wrong: ${event.message}", outcomes = event.outcomes, complete = false)
                        remapOutcomes()
                    }
                }
                publish()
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
                    dispatchers = container.dispatchers,
                )
            }
        }
    }
}
