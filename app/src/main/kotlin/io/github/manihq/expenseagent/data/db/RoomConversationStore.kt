package io.github.manihq.expenseagent.data.db

import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.ConversationStore
import io.github.manihq.expenseagent.agent.OutcomeCodec
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.core.AppDispatchers
import io.github.manihq.expenseagent.core.DefaultAppDispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Room-backed chat history. The query runs on IO; decoding each message's outcome JSON is
 * CPU work, so it runs on Default. Encoding happens on Default before the write hops to IO.
 */
class RoomConversationStore(
    private val dao: MessageDao,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
) : ConversationStore {

    override fun observe(): Flow<List<ChatMessage>> = dao.observeAll()
        .distinctUntilChanged()
        .flowOn(dispatchers.io)
        .map { list -> list.map { it.toDomain() } }
        .flowOn(dispatchers.default)

    override suspend fun save(message: ChatMessage) {
        val entity = withContext(dispatchers.default) {
            MessageEntity(
                id = message.id,
                role = message.role.name,
                text = message.text,
                createdAt = message.createdAt,
                outcomesJson = OutcomeCodec.encode(message.outcomes),
                complete = message.complete,
            )
        }
        withContext(dispatchers.io) { dao.upsert(entity) }
    }

    override suspend fun clear() = withContext(dispatchers.io) { dao.clear() }

    private fun MessageEntity.toDomain() = ChatMessage(
        id = id,
        role = Role.valueOf(role),
        text = text,
        createdAt = createdAt,
        outcomes = OutcomeCodec.decode(outcomesJson),
        complete = complete,
    )
}
