package io.github.manihq.expenseagent.performance

import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.ExpenseTools
import io.github.manihq.expenseagent.agent.LocalIntentParser
import io.github.manihq.expenseagent.agent.OutcomeCodec
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.agent.ToolOutcome
import io.github.manihq.expenseagent.core.Json
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.fakes.InMemoryExpenseRepository
import io.github.manihq.expenseagent.fakes.TestAppDispatchers
import io.github.manihq.expenseagent.ui.chat.ChatUiMapper
import io.github.manihq.expenseagent.ui.overview.OverviewViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

/**
 * Drives every `@PerformanceGuard` function with realistic, deterministic data.
 *
 * In a normal test run this is just a functional test. With `-PperformanceGuard=true` the
 * guarded functions are timed while it runs, and `performanceGuardCheck` compares their
 * percentiles with performance-baseline.json. Each function is called hundreds of times,
 * well above the 30-sample minimum, so JIT warm-up doesn't dominate the percentiles, with workloads sized like a heavy user's data (a year of expenses,
 * a long conversation) so the timings are in a range where a regression is measurable.
 */
class HotPathPerformanceTest {

    private val today = LocalDate.of(2026, 12, 4)
    private val repository = InMemoryExpenseRepository()
    private val tools = ExpenseTools(repository, { today }, { "USD" })
    private val parser = LocalIntentParser { today }

    private val phrases = listOf(
        "Log \$45 lunch with client",
        "spent 12.50 on uber yesterday",
        "₹250 movie tickets 2 days ago",
        "coffee 4.75",
        "paid 1,299.99 for a new phone",
        "€8 breakfast",
        "Set my food budget to \$300",
        "How much did I spend on transport this week?",
        "undo",
        "hello there",
    )

    /** A year of expenses: about 4 a day, across every category. */
    private suspend fun seedYear() {
        val random = Random(42)
        val categories = Category.entries
        var n = 0
        for (daysAgo in 0 until 365) {
            repeat(1 + random.nextInt(7)) {
                val category = categories[random.nextInt(categories.size)]
                val amount = 1 + random.nextInt(20_000) / 100.0
                val args = """{"amount": $amount, "category": "${category.name}", "note": "Item $n", "date": "${today.minusDays(daysAgo.toLong())}"}"""
                tools.execute(ExpenseTools.LOG_EXPENSE, args, "seed#${n++}")
            }
        }
        listOf("FOOD" to 400, "TRANSPORT" to 150, "SHOPPING" to 300, "ENTERTAINMENT" to 100).forEach { (c, a) ->
            tools.execute(ExpenseTools.SET_BUDGET, """{"category": "$c", "amount": $a}""", "budget#$c")
        }
    }

    @Test
    fun `parses everyday phrasings`() {
        repeat(100) {
            phrases.forEach { parser.parse(it) }
        }
        assertTrue(parser.parse(phrases.first()) is LocalIntentParser.Intent.Tool)
    }

    @Test
    fun `executes tools against a year of data`() = runTest {
        seedYear()
        assertTrue(repository.expenses.value.size > 1_000)
        repeat(40) { i ->
            tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 9.99, "category": "FOOD", "note": "Lunch $i"}""", "perf#$i")
            tools.execute(ExpenseTools.SPENDING_SUMMARY, """{"period": "MONTH"}""", "perf-sum#$i")
            tools.execute(ExpenseTools.SPENDING_SUMMARY, """{"period": "WEEK", "category": "TRANSPORT"}""", "perf-week#$i")
        }
    }

    @Test
    fun `builds the overview for a year of expenses`() = runTest {
        seedYear()
        val vm = OverviewViewModel(repository, flowOf("USD"), TestAppDispatchers(Dispatchers.Unconfined), today = { today })
        val expenses = repository.expenses.value
        val budgets = repository.budgets.value
        // Enough calls that the first, not-yet-JIT-optimised ones don't move the median: with a
        // few hundred calls the timings are split between interpreted/C1 and C2 code and the
        // p50 flips between the two from run to run.
        repeat(1_000) {
            val state = vm.build(expenses, budgets, "USD")
            assertFalse(state.loading)
        }
    }

    @Test
    fun `encodes, decodes and maps a long conversation`() = runTest {
        seedYear()
        // 200 assistant replies, each carrying the result cards a real turn would produce.
        val outcomes: List<List<ToolOutcome>> = (0 until 200).map { i ->
            listOf(
                tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": ${5 + i % 40}, "category": "FOOD", "note": "Meal $i"}""", "conv#$i"),
                tools.execute(ExpenseTools.SPENDING_SUMMARY, """{"period": "MONTH"}""", "conv-sum#$i"),
            )
        }
        val messages = outcomes.mapIndexed { i, o -> ChatMessage("m$i", Role.ASSISTANT, "Logged it.", createdAt = i.toLong(), outcomes = o) }

        repeat(40) {
            val encoded = outcomes.map(OutcomeCodec::encode)
            val decoded = encoded.map(OutcomeCodec::decode)
            assertEquals(outcomes.size, decoded.size)
            messages.forEach { ChatUiMapper.message(it, today) }
        }
        // Json.parse is also exercised (thousands of times) by every tool call and decode above.
        assertTrue(Json.parse("""{"ok": true}""") is Map<*, *>)
    }
}
