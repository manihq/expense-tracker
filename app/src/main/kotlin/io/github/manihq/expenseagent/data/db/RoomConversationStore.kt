package io.github.manihq.expenseagent.data.db

import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.ConversationStore
import io.github.manihq.expenseagent.agent.OutcomeCodec
import io.github.manihq.expenseagent.agent.Role
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomConversationStore(private val dao: MessageDao) : ConversationStore {

    override fun observe(): Flow<List<ChatMessage>> = dao.observeAll().map { list ->
        list.map {
            ChatMessage(
                id = it.id,
                role = Role.valueOf(it.role),
                text = it.text,
                createdAt = it.createdAt,
                outcomes = OutcomeCodec.decode(it.outcomesJson),
                complete = it.complete,
            )
        }
    }

    override suspend fun save(message: ChatMessage) {
        dao.upsert(
            MessageEntity(
                id = message.id,
                role = message.role.name,
                text = message.text,
                createdAt = message.createdAt,
                outcomesJson = OutcomeCodec.encode(message.outcomes),
                complete = message.complete,
            ),
        )
    }

    override suspend fun clear() = dao.clear()
}
