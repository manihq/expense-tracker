package io.github.manihq.expenseagent.agent

import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.fakes.InMemoryExpenseRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.util.Locale

/**
 * End-to-end agent turns: a mocked model (MockK) drives real tools against an in-memory
 * repository, covering intent resolution, tool execution and recovery from failures.
 */
class ExpenseAgentIntegrationTest {

    private val today = LocalDate.of(2026, 11, 29)
    private val repository = InMemoryExpenseRepository()
    private val llm = mockk<LlmClient>()
    private val sentToModel = mutableListOf<List<LlmMessage>>()
    private val agent = ExpenseAgent(
        llm = llm,
        tools = ExpenseTools(repository, { today }, { "USD" }),
        parser = LocalIntentParser { today },
        today = { today },
        defaultCurrency = { "USD" },
        locale = { Locale.US },
    )

    /** Each call to the model returns the next scripted stream and records what it was sent. */
    private fun scriptModel(vararg rounds: List<LlmChunk>) {
        every { llm.isConfigured } returns true
        var call = 0
        every { llm.stream(any(), any()) } answers {
            sentToModel += firstArg<List<LlmMessage>>().toList()
            flowOf(*rounds[call++].toTypedArray())
        }
    }

    private fun toolCall(name: String, args: String, id: String = "call_1", index: Int = 0) = listOf(
        LlmChunk.ToolCallDelta(index, id, name, args.take(args.length / 2)),
        LlmChunk.ToolCallDelta(index, null, null, args.drop(args.length / 2)),
        LlmChunk.Finished("tool_calls"),
    )

    private fun text(vararg parts: String) = parts.map { LlmChunk.Text(it) } + LlmChunk.Finished("stop")

    @Test
    fun `model resolves the intent, the tool runs and the reply streams`() = runTest {
        scriptModel(
            toolCall(ExpenseTools.LOG_EXPENSE, """{"amount": 45, "category": "FOOD", "note": "Lunch with client"}"""),
            text("Logged ", "$45 for lunch ", "with your client."),
        )

        val events = agent.respond("turn-1", emptyList(), "Log \$45 lunch with client").toList()

        assertEquals(AgentEvent.ToolStarted(ExpenseTools.LOG_EXPENSE), events[0])
        val logged = (events[1] as AgentEvent.ToolFinished).outcome as ToolOutcome.ExpenseLogged
        assertEquals(Money(4500, "USD"), logged.expense.amount)
        assertEquals(Category.FOOD, logged.expense.category)
        assertEquals(listOf("Logged ", "$45 for lunch ", "with your client."), events.filterIsInstance<AgentEvent.TextDelta>().map { it.text })
        val completed = events.last() as AgentEvent.Completed
        assertEquals("Logged $45 for lunch with your client.", completed.text)
        assertEquals(1, repository.expenses.value.size)

        // The tool result went back to the model with the original call id.
        val toolResult = sentToModel[1].last() as LlmMessage.Tool
        assertEquals("call_1", toolResult.toolCallId)
        assertTrue(toolResult.content.contains("\"status\":\"logged\""))
        assertTrue(sentToModel[0].first() is LlmMessage.System)
    }

    @Test
    fun `several tool calls in one response all run`() = runTest {
        scriptModel(
            toolCall(ExpenseTools.SET_BUDGET, """{"category": "TRANSPORT", "amount": 50}""", id = "a", index = 0) +
                toolCall(ExpenseTools.LOG_EXPENSE, """{"amount": 45, "category": "TRANSPORT", "note": "Taxi"}""", id = "b", index = 1),
            text("Budget set and taxi logged."),
        )

        val outcomes = (agent.respond("turn-2", emptyList(), "budget 50 for transport and log a 45 taxi").toList().last() as AgentEvent.Completed).outcomes

        assertTrue(outcomes[0] is ToolOutcome.BudgetSet)
        assertTrue((outcomes[1] as ToolOutcome.ExpenseLogged).budget is BudgetStatus.NearLimit)
    }

    @Test
    fun `invalid tool arguments are reported back so the model can recover`() = runTest {
        scriptModel(
            toolCall(ExpenseTools.LOG_EXPENSE, """{"amount": -10, "category": "FOOD", "note": "refund?"}"""),
            text("How much did you actually spend?"),
        )

        val events = agent.respond("turn-3", emptyList(), "log minus ten").toList()

        assertTrue((events[1] as AgentEvent.ToolFinished).outcome is ToolOutcome.Rejected)
        assertTrue((sentToModel[1].last() as LlmMessage.Tool).content.contains("\"status\":\"error\""))
        assertTrue(repository.expenses.value.isEmpty())
        assertEquals("How much did you actually spend?", (events.last() as AgentEvent.Completed).text)
    }

    @Test
    fun `without a configured model the on-device parser handles the turn`() = runTest {
        every { llm.isConfigured } returns false

        val completed = agent.respond("turn-4", emptyList(), "Log \$45 lunch with client").toList().last() as AgentEvent.Completed

        verify(exactly = 0) { llm.stream(any(), any()) }
        assertTrue(completed.text.startsWith("Logged $45 for lunch with client"))
        assertEquals("Lunch with client", repository.expenses.value.single().note)
    }

    @Test
    fun `a network failure mid-turn keeps completed work, and retrying does not duplicate it`() = runTest {
        every { llm.isConfigured } returns true
        var attempt = 0
        every { llm.stream(any(), any()) } answers {
            attempt++
            when (attempt) {
                1 -> flowOf(*toolCall(ExpenseTools.LOG_EXPENSE, """{"amount": 12, "category": "TRANSPORT", "note": "Uber"}""").toTypedArray())
                2 -> flow { emit(LlmChunk.Text("Logged ")); throw IOException("connection reset") }
                3 -> flowOf(*toolCall(ExpenseTools.LOG_EXPENSE, """{"amount": 12, "category": "TRANSPORT", "note": "Uber"}""", id = "call_new").toTypedArray())
                else -> flowOf(*text("Logged $12 for Uber.").toTypedArray())
            }
        }

        val failed = agent.respond("turn-5", emptyList(), "12 for uber").toList().last() as AgentEvent.Failed
        assertEquals("connection reset", failed.message)
        assertTrue(failed.outcomes.single() is ToolOutcome.ExpenseLogged)

        // State recovery: the same turn is re-run (new call ids from the model, same turn id).
        val retried = agent.respond("turn-5", emptyList(), "12 for uber").toList().last() as AgentEvent.Completed
        assertEquals("Logged $12 for Uber.", retried.text)
        assertEquals(1, repository.expenses.value.size)
    }

    @Test
    fun `history is sent to the model, minus unfinished replies`() = runTest {
        scriptModel(text("Sure."))
        val history = listOf(
            ChatMessage("1", Role.USER, "I set a food budget", 1),
            ChatMessage("2", Role.ASSISTANT, "Done", 2),
            ChatMessage("3", Role.USER, "log 5 coffee", 3),
            ChatMessage("4", Role.ASSISTANT, "Something went wrong", 4, complete = false),
        )

        agent.respond("turn-6", history, "thanks").toList()

        val sent = sentToModel.single()
        assertEquals(listOf("I set a food budget", "Done", "log 5 coffee", "thanks"), sent.drop(1).map {
            when (it) {
                is LlmMessage.User -> it.content
                is LlmMessage.Assistant -> it.content
                else -> error("unexpected $it")
            }
        })
    }

    @Test
    fun `a model that keeps calling tools is stopped after the round limit`() = runTest {
        every { llm.isConfigured } returns true
        every { llm.stream(any(), any()) } answers {
            flowOf(*toolCall(ExpenseTools.SPENDING_SUMMARY, """{"period": "TODAY"}""").toTypedArray())
        }

        val events = agent.respond("turn-7", emptyList(), "how much today").toList()

        verify(exactly = 5) { llm.stream(any(), any()) }
        assertTrue(events.last() is AgentEvent.Completed)
    }

    @Test
    fun `offline delete removes the described expense and replies with the device locale`() = runTest {
        every { llm.isConfigured } returns false
        val german = ExpenseAgent(llm, ExpenseTools(repository, { today }, { "EUR" }), LocalIntentParser { today }, { today }, { "EUR" }, locale = { Locale.GERMANY })
        german.respond("t1", emptyList(), "12,50 uber yesterday").toList()
        german.respond("t2", emptyList(), "4 coffee").toList()

        val completed = german.respond("t3", emptyList(), "remove yesterday's uber").toList().last() as AgentEvent.Completed

        assertTrue(completed.outcomes.single() is ToolOutcome.Deleted)
        // German formatting: decimal comma, euro sign after the amount.
        assertTrue(completed.text, completed.text.contains("12,50") && completed.text.contains("€"))
        assertEquals(listOf("Coffee"), repository.expenses.value.map { it.note })
    }

    @Test
    fun `offline help shows example amounts in the user's currency and locale`() = runTest {
        every { llm.isConfigured } returns false
        val indian = ExpenseAgent(llm, ExpenseTools(repository, { today }, { "INR" }), LocalIntentParser { today }, { today }, { "INR" }, locale = { Locale.forLanguageTag("en-IN") })

        val completed = indian.respond("t1", emptyList(), "hello").toList().last() as AgentEvent.Completed

        assertTrue(completed.text, completed.text.contains("₹"))
        assertTrue(completed.text, completed.text.contains("Remove yesterday's uber"))
    }

    @Test
    fun `an ambiguous delete is sent back to the model with the candidates`() = runTest {
        repository.add(io.github.manihq.expenseagent.domain.Expense(amount = Money(1200, "USD"), category = Category.TRANSPORT, note = "Uber to office", date = today))
        repository.add(io.github.manihq.expenseagent.domain.Expense(amount = Money(900, "USD"), category = Category.TRANSPORT, note = "Uber home", date = today))
        scriptModel(
            toolCall(ExpenseTools.DELETE_EXPENSE, """{"match": "uber"}"""),
            text("Which one: the ride to the office or home?"),
        )

        val completed = agent.respond("turn-9", emptyList(), "delete the uber").toList().last() as AgentEvent.Completed

        val toolResult = sentToModel.last().filterIsInstance<LlmMessage.Tool>().single()
        assertTrue(toolResult.toString(), toolResult.toString().contains("2 expenses match"))
        assertEquals(2, repository.expenses.value.size)
        assertEquals("Which one: the ride to the office or home?", completed.text)
    }
}
