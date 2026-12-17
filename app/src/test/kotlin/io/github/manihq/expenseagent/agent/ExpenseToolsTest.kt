package io.github.manihq.expenseagent.agent

import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.fakes.InMemoryExpenseRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExpenseToolsTest {

    private val today = LocalDate.of(2026, 11, 29)
    private val repository = InMemoryExpenseRepository()
    private val tools = ExpenseTools(repository, { today }, { "USD" })

    @Test
    fun `logs a valid expense in minor units`() = runTest {
        val outcome = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 45.5, "category": "FOOD", "note": "lunch"}""", "t#0")
        outcome as ToolOutcome.ExpenseLogged
        assertEquals(Money(4550, "USD"), outcome.expense.amount)
        assertEquals("Lunch", outcome.expense.note)
        assertEquals(today, outcome.expense.date)
        assertEquals(1, repository.expenses.value.size)
    }

    @Test
    fun `rejects values the model might hallucinate`() = runTest {
        val cases = listOf(
            """{"amount": -5, "category": "FOOD", "note": "x"}""",
            """{"amount": 0, "category": "FOOD", "note": "x"}""",
            """{"amount": 5000000, "category": "FOOD", "note": "x"}""",
            """{"category": "FOOD", "note": "x"}""",
            """{"amount": 5, "category": "FOOD", "note": "x", "date": "2027-01-01"}""",
            """{"amount": 5, "category": "FOOD", "note": "x", "date": "yesterday"}""",
            """not json""",
        )
        cases.forEach { args ->
            assertTrue(args, tools.execute(ExpenseTools.LOG_EXPENSE, args, "x") is ToolOutcome.Rejected)
        }
        assertTrue(tools.execute("transfer_money", "{}", "x") is ToolOutcome.Rejected)
        assertTrue(repository.expenses.value.isEmpty())
    }

    @Test
    fun `unknown categories become OTHER`() = runTest {
        val outcome = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 3, "category": "PETS", "note": "treats"}""", "t#0")
        assertEquals(Category.OTHER, (outcome as ToolOutcome.ExpenseLogged).expense.category)
    }

    @Test
    fun `the same source id is only logged once`() = runTest {
        val args = """{"amount": 9, "category": "FOOD", "note": "snack"}"""
        val first = tools.execute(ExpenseTools.LOG_EXPENSE, args, "turn-1#0") as ToolOutcome.ExpenseLogged
        val second = tools.execute(ExpenseTools.LOG_EXPENSE, args, "turn-1#0") as ToolOutcome.ExpenseLogged
        assertEquals(first.expense.id, second.expense.id)
        assertEquals(1, repository.expenses.value.size)
    }

    @Test
    fun `budget validation follows month to date spending`() = runTest {
        tools.execute(ExpenseTools.SET_BUDGET, """{"category": "FOOD", "amount": 100}""", "b")
        val within = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 50, "category": "FOOD", "note": "a"}""", "1") as ToolOutcome.ExpenseLogged
        val near = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 35, "category": "FOOD", "note": "b"}""", "2") as ToolOutcome.ExpenseLogged
        val over = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 20, "category": "FOOD", "note": "c"}""", "3") as ToolOutcome.ExpenseLogged
        val lastMonth = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 500, "category": "FOOD", "note": "d", "date": "2026-10-31"}""", "4") as ToolOutcome.ExpenseLogged

        assertTrue(within.budget is BudgetStatus.WithinBudget)
        assertTrue(near.budget is BudgetStatus.NearLimit)
        assertEquals(BudgetStatus.Exceeded(Money(10500, "USD"), Money(10000, "USD")), over.budget)
        assertTrue("October spending must not count against November", lastMonth.budget is BudgetStatus.Exceeded && (lastMonth.budget as BudgetStatus.Exceeded).spent == Money(50000, "USD"))
    }

    @Test
    fun `summary groups by category for the period`() = runTest {
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 10, "category": "FOOD", "note": "a"}""", "1")
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 30, "category": "TRANSPORT", "note": "b"}""", "2")
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 99, "category": "FOOD", "note": "old", "date": "2026-10-01"}""", "3")

        val summary = (tools.execute(ExpenseTools.SPENDING_SUMMARY, """{"period": "MONTH"}""", "s") as ToolOutcome.Summary).summary
        assertEquals(Money(4000, "USD"), summary.total)
        assertEquals(2, summary.count)
        assertEquals(Money(3000, "USD"), summary.byCategory[Category.TRANSPORT])
    }

    @Test
    fun `undo removes the latest expense`() = runTest {
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 10, "category": "FOOD", "note": "keep"}""", "1")
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 20, "category": "FOOD", "note": "oops"}""", "2")
        val undone = tools.execute(ExpenseTools.UNDO_LAST, "{}", "u") as ToolOutcome.Undone
        assertEquals("Oops", undone.expense?.note)
        assertEquals(listOf("Keep"), repository.expenses.value.map { it.note })
    }

    @Test
    fun `amounts that round to zero minor units are rejected`() = runTest {
        val tiny = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 0.004, "category": "FOOD", "note": "x"}""", "t#0")
        assertTrue(tiny is ToolOutcome.Rejected)
        val yen = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 0.4, "currency": "JPY", "category": "FOOD", "note": "x"}""", "t#1")
        assertTrue(yen is ToolOutcome.Rejected)
        val budget = tools.execute(ExpenseTools.SET_BUDGET, """{"amount": 0.001, "category": "FOOD"}""", "t#2")
        assertTrue(budget is ToolOutcome.Rejected)
        assertTrue(repository.expenses.value.isEmpty())
    }

    @Test
    fun `currencies must be real ISO codes`() = runTest {
        listOf("\$", "dollars", "US", "QQQ").forEach { code ->
            val outcome = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 5, "currency": "$code", "category": "FOOD", "note": "x"}""", "t#$code")
            assertTrue(code, outcome is ToolOutcome.Rejected)
        }
        assertTrue(repository.expenses.value.isEmpty())

        val lower = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 5, "currency": "eur", "category": "FOOD", "note": "x"}""", "t#ok")
        assertEquals("EUR", (lower as ToolOutcome.ExpenseLogged).expense.amount.currency)
        val blank = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 5, "currency": " ", "category": "FOOD", "note": "x"}""", "t#blank")
        assertEquals("USD", (blank as ToolOutcome.ExpenseLogged).expense.amount.currency)
    }

    @Test
    fun `numeric strings from the model are accepted as amounts`() = runTest {
        val outcome = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": "1,250.75", "category": "FOOD", "note": "x"}""", "t#0")
        assertEquals(Money(125075, "USD"), (outcome as ToolOutcome.ExpenseLogged).expense.amount)
        val nan = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": "NaN", "category": "FOOD", "note": "x"}""", "t#1")
        assertTrue(nan is ToolOutcome.Rejected)
    }

    @Test
    fun `string amounts with a decimal comma are not read 100 times too large`() = runTest {
        val cases = mapOf("12,50" to 1250L, "1,250" to 125000L, "1.250,75" to 125075L, "1,250.75" to 125075L)
        cases.entries.forEachIndexed { i, (text, minor) ->
            val outcome = tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": "$text", "category": "FOOD", "note": "x"}""", "dc#$i")
            assertEquals(text, Money(minor, "USD"), (outcome as ToolOutcome.ExpenseLogged).expense.amount)
        }
    }

    @Test
    fun `changing the default currency reports budget mismatches and other-currency spending`() = runTest {
        var currency = "USD"
        val switching = ExpenseTools(repository, { today }, { currency })
        switching.execute(ExpenseTools.SET_BUDGET, """{"category": "FOOD", "amount": 100}""", "b")
        switching.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 40, "category": "FOOD", "note": "a"}""", "1")

        currency = "INR"
        val logged = switching.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 500, "category": "FOOD", "note": "b"}""", "2") as ToolOutcome.ExpenseLogged
        assertEquals(BudgetStatus.CurrencyMismatch(Money(10000, "USD"), "INR"), logged.budget)

        val summary = (switching.execute(ExpenseTools.SPENDING_SUMMARY, """{"period": "MONTH"}""", "s") as ToolOutcome.Summary).summary
        assertEquals(Money(50000, "INR"), summary.total)
        assertEquals(1, summary.count)
        assertEquals(mapOf("USD" to Money(4000, "USD")), summary.otherCurrencies)
        assertTrue(ToolOutcome.Summary(summary).toJson().contains("\"not_included_other_currencies\":{\"USD\":\"40.00\"}"))
    }

    @Test
    fun `delete finds an expense by description and day`() = runTest {
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 12, "category": "TRANSPORT", "note": "Uber", "date": "2026-11-28"}""", "1")
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 15, "category": "TRANSPORT", "note": "Uber"}""", "2")

        val deleted = tools.execute(ExpenseTools.DELETE_EXPENSE, """{"match": "uber", "on_date": "2026-11-28"}""", "d") as ToolOutcome.Deleted

        assertEquals(Money(1200, "USD"), deleted.expense.amount)
        assertEquals(listOf(today), repository.expenses.value.map { it.date })
        assertTrue(deleted.toJson().contains("\"status\":\"deleted\""))
    }

    @Test
    fun `yesterday in the match text narrows the day`() = runTest {
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 12, "category": "TRANSPORT", "note": "Uber", "date": "2026-11-28"}""", "1")
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 15, "category": "TRANSPORT", "note": "Uber"}""", "2")

        val deleted = tools.execute(ExpenseTools.DELETE_EXPENSE, """{"match": "yesterday's uber"}""", "d") as ToolOutcome.Deleted

        assertEquals(today.minusDays(1), deleted.expense.date)
    }

    @Test
    fun `an ambiguous or unknown lookup deletes nothing`() = runTest {
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 12, "category": "TRANSPORT", "note": "Uber to office"}""", "1")
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 15, "category": "TRANSPORT", "note": "Uber home"}""", "2")

        val ambiguous = tools.execute(ExpenseTools.DELETE_EXPENSE, """{"match": "uber"}""", "d") as ToolOutcome.Rejected
        assertTrue(ambiguous.reason, ambiguous.reason.startsWith("2 expenses match"))
        assertTrue(ambiguous.reason, ambiguous.reason.contains("id 1") && ambiguous.reason.contains("id 2"))

        assertTrue(tools.execute(ExpenseTools.DELETE_EXPENSE, """{"match": "taxi"}""", "d") is ToolOutcome.Rejected)
        assertTrue(tools.execute(ExpenseTools.DELETE_EXPENSE, """{"id": 99}""", "d") is ToolOutcome.Rejected)
        assertTrue(tools.execute(ExpenseTools.DELETE_EXPENSE, "{}", "d") is ToolOutcome.Rejected)
        assertEquals(2, repository.expenses.value.size)

        val byId = tools.execute(ExpenseTools.DELETE_EXPENSE, """{"id": 2}""", "d") as ToolOutcome.Deleted
        assertEquals("Uber home", byId.expense.note)
    }

    @Test
    fun `edit changes only the given fields and keeps the source id`() = runTest {
        tools.execute(ExpenseTools.SET_BUDGET, """{"category": "TRAVEL", "amount": 100}""", "b")
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 12, "category": "TRANSPORT", "note": "Uber"}""", "turn#0")

        val edited = tools.execute(
            ExpenseTools.EDIT_EXPENSE,
            """{"match": "uber", "amount": 150, "category": "TRAVEL", "date": "2026-11-27"}""",
            "e",
        ) as ToolOutcome.Edited

        assertEquals(Money(1200, "USD"), edited.before.amount)
        val stored = repository.expenses.value.single()
        assertEquals(Money(15000, "USD"), stored.amount)
        assertEquals(Category.TRAVEL, stored.category)
        assertEquals("Uber", stored.note)
        assertEquals(LocalDate.of(2026, 11, 27), stored.date)
        assertEquals("turn#0", stored.sourceId)
        assertTrue(edited.budget is BudgetStatus.Exceeded)
    }

    @Test
    fun `edit applies the same validation as logging`() = runTest {
        tools.execute(ExpenseTools.LOG_EXPENSE, """{"amount": 12, "category": "FOOD", "note": "Lunch"}""", "1")
        val bad = listOf(
            """{"id": 1, "amount": -3}""",
            """{"id": 1, "amount": 0.001}""",
            """{"id": 1, "date": "2027-01-01"}""",
            """{"id": 1, "currency": "XYZ"}""",
            """{"id": 1}""",
        )
        bad.forEach { args -> assertTrue(args, tools.execute(ExpenseTools.EDIT_EXPENSE, args, "e") is ToolOutcome.Rejected) }
        assertEquals(Money(1200, "USD"), repository.expenses.value.single().amount)

        // Changing only the currency keeps the number, in the new currency's minor units.
        val yen = tools.execute(ExpenseTools.EDIT_EXPENSE, """{"id": 1, "currency": "jpy"}""", "e") as ToolOutcome.Edited
        assertEquals(Money(12, "JPY"), yen.after.amount)
    }
}
