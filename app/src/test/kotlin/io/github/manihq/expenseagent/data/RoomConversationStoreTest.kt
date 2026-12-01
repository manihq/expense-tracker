package io.github.manihq.expenseagent.data

import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.OutcomeCodec
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.agent.ToolOutcome
import io.github.manihq.expenseagent.data.db.MessageDao
import io.github.manihq.expenseagent.data.db.MessageEntity
import io.github.manihq.expenseagent.data.db.RoomConversationStore
import io.github.manihq.expenseagent.fakes.TestAppDispatchers
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RoomConversationStoreTest {

    private val dao = mockk<MessageDao>()

    @Test
    fun `saves messages as entities with encoded outcomes`() = runTest {
        val store = RoomConversationStore(dao, TestAppDispatchers(UnconfinedTestDispatcher(testScheduler)))
        val saved = slot<MessageEntity>()
        coEvery { dao.upsert(capture(saved)) } just runs
        val outcomes = listOf(ToolOutcome.Rejected("amount must be positive"))

        store.save(ChatMessage("m1:reply", Role.ASSISTANT, "I couldn't do that.", 42, outcomes, complete = false))

        assertEquals(
            MessageEntity(
                id = "m1:reply",
                role = "ASSISTANT",
                text = "I couldn't do that.",
                createdAt = 42,
                outcomesJson = OutcomeCodec.encode(outcomes),
                complete = false,
            ),
            saved.captured,
        )
    }

    @Test
    fun `observes entities as chat messages`() = runTest {
        val store = RoomConversationStore(dao, TestAppDispatchers(UnconfinedTestDispatcher(testScheduler)))
        val outcomes = listOf(ToolOutcome.Rejected("nope"))
        every { dao.observeAll() } returns flowOf(
            listOf(
                MessageEntity("m1", "USER", "log 5 coffee", 1, "[]", true),
                MessageEntity("m1:reply", "ASSISTANT", "Nope.", 2, OutcomeCodec.encode(outcomes), false),
            ),
        )

        assertEquals(
            listOf(
                ChatMessage("m1", Role.USER, "log 5 coffee", 1),
                ChatMessage("m1:reply", Role.ASSISTANT, "Nope.", 2, outcomes, complete = false),
            ),
            store.observe().first(),
        )
    }

    @Test
    fun `clear deletes every message`() = runTest {
        val store = RoomConversationStore(dao, TestAppDispatchers(UnconfinedTestDispatcher(testScheduler)))
        coEvery { dao.clear() } just runs

        store.clear()

        coVerify(exactly = 1) { dao.clear() }
    }
}
