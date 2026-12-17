package io.github.manihq.expenseagent.data

import io.github.manihq.expenseagent.agent.OutcomeCodec
import io.github.manihq.expenseagent.agent.ToolOutcome
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.domain.SpendingSummary
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class OutcomeCodecTest {

    private val expense = Expense(7, Money(4500, "USD"), Category.FOOD, "Lunch with client", LocalDate.of(2026, 11, 29), "t#0")

    @Test
    fun `every outcome survives a round trip`() {
        val outcomes = listOf(
            ToolOutcome.ExpenseLogged(expense, BudgetStatus.NearLimit(Money(8500, "USD"), Money(10000, "USD"))),
            ToolOutcome.ExpenseLogged(expense, BudgetStatus.NoBudget),
            ToolOutcome.ExpenseLogged(expense, BudgetStatus.CurrencyMismatch(Money(2000000, "INR"), "USD")),
            ToolOutcome.BudgetSet(Category.TRAVEL, Money(50000, "USD")),
            ToolOutcome.Summary(
                SpendingSummary(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 29), Money(9000, "USD"), mapOf(Category.FOOD to Money(9000, "USD")), 3),
            ),
            ToolOutcome.Summary(
                SpendingSummary(
                    LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 29), Money(9000, "USD"), mapOf(Category.FOOD to Money(9000, "USD")), 3,
                    otherCurrencies = mapOf("EUR" to Money(2000, "EUR")),
                ),
            ),
            ToolOutcome.Undone(expense),
            ToolOutcome.Undone(null),
            ToolOutcome.Deleted(expense),
            ToolOutcome.Edited(
                expense,
                expense.copy(amount = Money(5000, "USD"), category = Category.WORK, note = "Client lunch"),
                BudgetStatus.Exceeded(Money(12000, "USD"), Money(10000, "USD")),
            ),
            ToolOutcome.Rejected("amount is required"),
        )
        assertEquals(outcomes, OutcomeCodec.decode(OutcomeCodec.encode(outcomes)))
    }

    @Test
    fun `corrupt data decodes to nothing instead of crashing`() {
        assertEquals(emptyList<ToolOutcome>(), OutcomeCodec.decode("{broken"))
        assertEquals(emptyList<ToolOutcome>(), OutcomeCodec.decode("[{\"type\":\"future-thing\"}]"))
    }
}
