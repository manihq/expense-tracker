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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID

@Immutable
data class ChatUiState(
    val messages: List<ChatMessageUi> = emptyList(),
    val input: String = "",
    /** A turn is in flight: from the moment Send is tapped until the reply is saved. */
    val responding: Boolean = false,
    /**
     * Waiting for the first sign of a reply (no bubble or tool yet), e.g. while the message is
     * being saved or a retry is reading history. The screen shows a "Thinking…" indicator.
     */
    val thinking: Boolean = false,
    /** True until the saved conversation has been read for the first time. */
    val loadingHistory: Boolean = false,
    /** Name of the tool currently running, for the "Logging expense…" indicator. */
    val activeTool: String? = null,
    /** The last turn never finished (error or the app was killed); it can be re-run safely. */
    val canRetry: Boolean = false,
    val assistantMode: String = "",
)

/** Saved history already mapped to UI models (done once per database change, on Default). */
private class SavedConversation(val messages: List<ChatMessageUi>, val needsRetry: Boolean)

/**
 * The turn in flight, shown on top of the saved history.
 *
 * [user] and [reply] are set the instant Send is tapped, before any database work, so the
 * user's bubble and the typing indicator appear immediately instead of after the Room write.
 * [waiting] stays true for the whole turn, including the gap before the first reply event.
 */
private data class LiveTurn(
    val user: ChatMessageUi? = null,
    val reply: ChatMessageUi? = null,
    val waiting: Boolean = false,
) {
    val active: Boolean get() = waiting || reply != null
}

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
    private val live = MutableStateFlow(LiveTurn())
    private val activeTool = MutableStateFlow<String?>(null)
    private var turn: Job? = null

    private val saved: Flow<SavedConversation> = store.observe()
        .map { list -> SavedConversation(list.map { ChatUiMapper.message(it, today()) }, needsRetry(list)) }
        .flowOn(dispatchers.default)

    val state: StateFlow<ChatUiState> = combine(
        saved,
        live,
        input,
        activeTool,
        assistantMode.distinctUntilChanged(),
    ) { history, turn, text, tool, mode ->
        val pending = listOfNotNull(turn.user, turn.reply)
        val messages = if (pending.isEmpty()) {
            history.messages
        } else {
            val pendingIds = pending.mapTo(HashSet()) { it.id }
            history.messages.filterNot { it.id in pendingIds } + pending
        }
        ChatUiState(
            messages = messages,
            input = text,
            responding = turn.active,
            thinking = turn.waiting && turn.reply == null && tool == null,
            loadingHistory = false,
            activeTool = tool,
            canRetry = !turn.active && history.needsRetry,
            assistantMode = mode,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState(loadingHistory = true))

    fun onInputChange(text: String) {
        input.value = text
    }

    fun send(text: String = input.value) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || isBusy()) return
        input.value = ""
        val user = ChatMessage(newId(), Role.USER, trimmed, now())
        // Publish the loading state synchronously, before reading or writing the database,
        // so there is no window where the input is cleared but nothing shows it was sent.
        live.value = LiveTurn(user = ChatUiMapper.message(user, today()), reply = placeholderReply(user), waiting = true)
        turn = launchTurn {
            val history = store.observe().first().filter { it.complete }
            store.save(user)
            runTurn(user, history)
        }
    }

    /** Re-runs the last unanswered turn. Tool calls are idempotent, so nothing is logged twice. */
    fun retry() {
        if (isBusy()) return
        live.value = LiveTurn(waiting = true)
        turn = launchTurn {
            val saved = store.observe().first()
            val lastUser = saved.lastOrNull { it.role == Role.USER } ?: return@launchTurn
            val history = saved.takeWhile { it.id != lastUser.id }.filter { it.complete }
            runTurn(lastUser, history)
        }
    }

    fun clearConversation() {
        turn?.cancel()
        viewModelScope.launch {
            live.value = LiveTurn()
            store.clear()
        }
    }

    private fun isBusy() = turn?.isActive == true || live.value.active

    /** Runs a turn and always clears the loading state afterwards, even on failure or cancel. */
    private fun launchTurn(block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } finally {
            live.value = LiveTurn()
            activeTool.value = null
        }
    }

    private fun placeholderReply(user: ChatMessage) =
        ChatMessageUi(id = replyId(user), role = Role.ASSISTANT, text = "", complete = false, streaming = true)

    /** Runs on the main thread: it only appends text and publishes state. */
    private suspend fun runTurn(user: ChatMessage, history: List<ChatMessage>) {
        // Deterministic id: a retried turn replaces its failed reply instead of adding another.
        var reply = ChatMessage(id = replyId(user), role = Role.ASSISTANT, text = "", createdAt = now(), complete = false)
        var outcomesUi = emptyList<OutcomeUi>()
        fun publish() {
            val bubble = ChatMessageUi(reply.id, reply.role, reply.text, reply.complete, streaming = !reply.complete, outcomes = outcomesUi)
            live.update { it.copy(reply = bubble) }
        }
        suspend fun remapOutcomes() {
            val current = reply
            outcomesUi = withContext(dispatchers.default) { ChatUiMapper.outcomes(current.id, current.outcomes, today()) }
        }

        publish()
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
    }

    private fun replyId(user: ChatMessage) = "${user.id}:reply"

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
