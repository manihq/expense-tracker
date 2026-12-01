package io.github.manihq.expenseagent.ui

import io.github.manihq.expenseagent.agent.AgentEvent
import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.ConversationStore
import io.github.manihq.expenseagent.agent.ExpenseAgent
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.agent.ToolOutcome
import io.github.manihq.expenseagent.fakes.InMemoryConversationStore
import io.github.manihq.expenseagent.fakes.TestAppDispatchers
import io.github.manihq.expenseagent.ui.chat.ChatViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val agent = mockk<ExpenseAgent>()
    private var ids = 0

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(store: ConversationStore) =
        ChatViewModel(
            store,
            agent,
            flowOf("On-device mode"),
            dispatchers = TestAppDispatchers(dispatcher),
            now = { 1_000L + ids },
            newId = { "m${++ids}" },
        )

    @Test
    fun `streams the reply into state, then persists it`() = runTest(dispatcher) {
        val events = Channel<AgentEvent>(Channel.UNLIMITED)
        every { agent.respond(any(), any(), any()) } returns events.consumeAsFlow()
        val store = InMemoryConversationStore()
        val vm = viewModel(store)
        backgroundScope.launch { vm.state.collect {} }

        vm.onInputChange("Log \$45 lunch with client")
        vm.send()
        events.send(AgentEvent.TextDelta("Logged "))
        events.send(AgentEvent.TextDelta("\$45"))

        val streaming = vm.state.value
        assertTrue(streaming.responding)
        assertEquals("", streaming.input)
        assertEquals("Logged \$45", streaming.messages.last().text)
        assertFalse(streaming.messages.last().complete)
        assertTrue(streaming.messages.last().streaming)
        assertEquals(1, store.messages.value.size) // only the user's message is saved so far

        events.send(AgentEvent.Completed("Logged \$45 for lunch.", emptyList()))
        events.close()

        val done = vm.state.value
        assertFalse(done.responding)
        assertEquals(listOf(Role.USER, Role.ASSISTANT), store.messages.value.map { it.role })
        assertEquals("Logged \$45 for lunch.", store.messages.value.last().text)
        assertFalse(done.canRetry)
    }

    @Test
    fun `shows which tool is running`() = runTest(dispatcher) {
        val events = Channel<AgentEvent>(Channel.UNLIMITED)
        every { agent.respond(any(), any(), any()) } returns events.consumeAsFlow()
        val vm = viewModel(InMemoryConversationStore())
        backgroundScope.launch { vm.state.collect {} }

        vm.send("log 5 coffee")
        events.send(AgentEvent.ToolStarted("log_expense"))
        assertEquals("log_expense", vm.state.value.activeTool)
        events.send(AgentEvent.ToolFinished(ToolOutcome.Rejected("nope")))
        assertEquals(null, vm.state.value.activeTool)
        events.close()
    }

    @Test
    fun `a failed turn can be retried with the same turn id`() = runTest(dispatcher) {
        every { agent.respond(any(), any(), any()) } returnsMany listOf(
            flowOf(AgentEvent.Failed("timeout", emptyList())),
            flowOf(AgentEvent.TextDelta("Done."), AgentEvent.Completed("Done.", emptyList())),
        )
        val store = InMemoryConversationStore()
        val vm = viewModel(store)
        backgroundScope.launch { vm.state.collect {} }

        vm.send("log 5 coffee")
        assertTrue(vm.state.value.canRetry)
        assertFalse(store.messages.value.last().complete)

        vm.retry()

        verify(exactly = 2) { agent.respond("m1", any(), "log 5 coffee") }
        assertFalse(vm.state.value.canRetry)
        // The retried reply replaced the failed one instead of adding a second bubble.
        assertEquals(listOf("log 5 coffee", "Done."), store.messages.value.map { it.text })
    }

    @Test
    fun `an unanswered message restored after process death offers a retry`() = runTest(dispatcher) {
        every { agent.respond(any(), any(), any()) } returns flowOf(AgentEvent.Completed("Logged.", emptyList()))
        val store = InMemoryConversationStore(
            listOf(
                ChatMessage("old-1", Role.USER, "hi", 1),
                ChatMessage("old-1:reply", Role.ASSISTANT, "Hello!", 2),
                ChatMessage("old-2", Role.USER, "log 9 snack", 3),
            ),
        )
        val vm = viewModel(store)
        backgroundScope.launch { vm.state.collect {} }

        assertTrue(vm.state.value.canRetry)
        vm.retry()

        verify { agent.respond("old-2", match { history -> history.map { it.id } == listOf("old-1", "old-1:reply") }, "log 9 snack") }
        assertEquals("Logged.", store.messages.value.last().text)
    }

    @Test
    fun `blank input and double sends are ignored`() = runTest(dispatcher) {
        val events = Channel<AgentEvent>(Channel.UNLIMITED)
        every { agent.respond(any(), any(), any()) } returns events.consumeAsFlow()
        val vm = viewModel(InMemoryConversationStore())
        backgroundScope.launch { vm.state.collect {} }

        vm.send("   ")
        vm.send("first")
        vm.send("second while busy")

        verify(exactly = 1) { agent.respond(any(), any(), any()) }
        events.close()
    }

    @Test
    fun `loading shows the moment Send is tapped, before the message is saved`() = runTest(dispatcher) {
        every { agent.respond(any(), any(), any()) } returns flowOf(AgentEvent.TextDelta("Done."), AgentEvent.Completed("Done.", emptyList()))
        // Holds the user's message write open, like a slow Room insert.
        val saveGate = CompletableDeferred<Unit>()
        val store = InMemoryConversationStore(beforeSave = { if (it.role == Role.USER) saveGate.await() })
        val vm = viewModel(store)
        backgroundScope.launch { vm.state.collect {} }

        vm.onInputChange("log 5 coffee")
        vm.send()

        val waiting = vm.state.value
        assertTrue(waiting.responding)
        assertFalse(waiting.canRetry) // no "didn't finish" flash while the turn is starting
        assertEquals("", waiting.input)
        assertEquals(listOf(Role.USER, Role.ASSISTANT), waiting.messages.map { it.role })
        assertEquals("log 5 coffee", waiting.messages.first().text)
        val typing = waiting.messages.last()
        assertTrue(typing.streaming)
        assertEquals("", typing.text) // empty streaming bubble renders the typing dots
        assertTrue(store.messages.value.isEmpty())
        verify(exactly = 0) { agent.respond(any(), any(), any()) }

        vm.send("a second message while waiting")
        saveGate.complete(Unit)
        advanceUntilIdle()

        val done = vm.state.value
        assertFalse(done.responding)
        assertFalse(done.thinking)
        // The optimistic bubbles are replaced by the saved ones, without duplicates.
        assertEquals(listOf("log 5 coffee", "Done."), done.messages.map { it.text })
        verify(exactly = 1) { agent.respond(any(), any(), any()) }
    }

    @Test
    fun `history loading and retry waiting are both reported`() = runTest(dispatcher) {
        every { agent.respond(any(), any(), any()) } returns flowOf(AgentEvent.Completed("Logged.", emptyList()))
        val backing = InMemoryConversationStore(listOf(ChatMessage("u1", Role.USER, "log 9 snack", 1)))
        // Every read of the saved conversation takes a moment, like a cold Room query.
        val slow = object : ConversationStore by backing {
            override fun observe(): Flow<List<ChatMessage>> = flow {
                delay(1_000)
                emitAll(backing.messages)
            }
        }
        val vm = viewModel(slow)
        backgroundScope.launch { vm.state.collect {} }

        assertTrue(vm.state.value.loadingHistory)
        advanceUntilIdle()
        assertFalse(vm.state.value.loadingHistory)
        assertTrue(vm.state.value.canRetry)

        vm.retry()

        val waiting = vm.state.value
        assertTrue(waiting.responding)
        assertTrue(waiting.thinking)
        assertFalse(waiting.canRetry)

        advanceUntilIdle()

        val done = vm.state.value
        assertFalse(done.responding)
        assertFalse(done.thinking)
        assertEquals(listOf("log 9 snack", "Logged."), done.messages.map { it.text })
    }

    @Test
    fun `thinking stops once a tool starts or text streams in`() = runTest(dispatcher) {
        val events = Channel<AgentEvent>(Channel.UNLIMITED)
        every { agent.respond(any(), any(), any()) } returns events.consumeAsFlow()
        val vm = viewModel(InMemoryConversationStore())
        backgroundScope.launch { vm.state.collect {} }

        vm.send("log 5 coffee")
        assertTrue(vm.state.value.responding)
        assertFalse(vm.state.value.thinking) // the typing bubble is already showing

        events.send(AgentEvent.ToolStarted("log_expense"))
        assertFalse(vm.state.value.thinking)
        assertEquals("log_expense", vm.state.value.activeTool)

        events.send(AgentEvent.TextDelta("Logged"))
        assertTrue(vm.state.value.responding)
        events.close()
    }

    @Test
    fun `a failed turn stops loading and offers a retry`() = runTest(dispatcher) {
        every { agent.respond(any(), any(), any()) } returns flowOf(AgentEvent.Failed("timeout", emptyList()))
        val vm = viewModel(InMemoryConversationStore())
        backgroundScope.launch { vm.state.collect {} }

        vm.send("log 5 coffee")

        val state = vm.state.value
        assertFalse(state.responding)
        assertFalse(state.thinking)
        assertEquals(null, state.activeTool)
        assertTrue(state.canRetry)
        assertEquals("Something went wrong: timeout", state.messages.last().text)
    }

    @Test
    fun `clearing the conversation mid-turn stops loading`() = runTest(dispatcher) {
        val events = Channel<AgentEvent>(Channel.UNLIMITED)
        // A channel flow can only be collected once, so the follow-up turn gets its own reply.
        every { agent.respond(any(), any(), any()) } returnsMany listOf(
            events.consumeAsFlow(),
            flowOf(AgentEvent.Completed("Logged.", emptyList())),
        )
        val store = InMemoryConversationStore()
        val vm = viewModel(store)
        backgroundScope.launch { vm.state.collect {} }

        vm.send("log 5 coffee")
        events.send(AgentEvent.ToolStarted("log_expense"))
        assertTrue(vm.state.value.responding)

        vm.clearConversation()

        val state = vm.state.value
        assertFalse(state.responding)
        assertEquals(null, state.activeTool)
        assertTrue(state.messages.isEmpty())
        assertTrue(store.messages.value.isEmpty())

        // A new message can be sent straight away.
        vm.send("log 6 tea")
        verify(exactly = 2) { agent.respond(any(), any(), any()) }
    }
}
