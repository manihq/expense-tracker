package io.github.manihq.expenseagent.agent

import kotlinx.coroutines.flow.Flow

/** Persists the chat so it survives process death and can be resumed. */
interface ConversationStore {
    fun observe(): Flow<List<ChatMessage>>
    suspend fun save(message: ChatMessage)
    suspend fun clear()
}
