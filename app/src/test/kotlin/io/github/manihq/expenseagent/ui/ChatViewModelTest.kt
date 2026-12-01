package io.github.manihq.expenseagent.ui

import io.github.manihq.expenseagent.agent.AgentEvent
import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.ExpenseAgent
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.agent.ToolOutcome
import io.github.manihq.expenseagent.fakes.InMemoryConversationStore
import io.github.manihq.expenseagent.fakes.TestAppDispatchers
import io.github.manihq.expenseagent.ui.chat.ChatViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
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

    private fun viewModel(store: InMemoryConversationStore) =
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
}
