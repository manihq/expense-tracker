package io.github.manihq.expenseagent.fakes

import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.ConversationStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * @param beforeSave runs before every write; tests use it to hold a save open (like a slow
 * Room write) and check what the UI shows in the meantime.
 */
class InMemoryConversationStore(
    initial: List<ChatMessage> = emptyList(),
    private val beforeSave: suspend (ChatMessage) -> Unit = {},
) : ConversationStore {
    val messages = MutableStateFlow(initial)

    override fun observe(): Flow<List<ChatMessage>> = messages

    override suspend fun save(message: ChatMessage) {
        beforeSave(message)
        val existing = messages.value.indexOfFirst { it.id == message.id }
        messages.value = if (existing >= 0) messages.value.toMutableList().also { it[existing] = message } else messages.value + message
    }

    override suspend fun clear() {
        messages.value = emptyList()
    }
}
