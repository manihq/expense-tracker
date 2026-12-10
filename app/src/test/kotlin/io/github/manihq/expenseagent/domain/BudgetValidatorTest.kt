package io.github.manihq.expenseagent.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class BudgetValidatorTest {

    private fun usd(dollars: Long) = Money(dollars * 100, "USD")
    private val food = Budget(Category.FOOD, usd(100))

    @Test
    fun `no budget means NoBudget`() {
        assertEquals(BudgetStatus.NoBudget, BudgetValidator.check(usd(50), null))
    }

    @Test
    fun `a budget in another currency is reported as a mismatch, not as no budget`() {
        assertEquals(BudgetStatus.CurrencyMismatch(usd(100), "EUR"), BudgetValidator.check(Money(5000, "EUR"), food))
        assertEquals(0f, BudgetStatus.CurrencyMismatch(usd(100), "EUR").fraction, 0f)
    }

    @Test
    fun `under 80 percent is within budget`() {
        assertEquals(BudgetStatus.WithinBudget(usd(79), usd(100)), BudgetValidator.check(usd(79), food))
        assertEquals(BudgetStatus.WithinBudget(usd(0), usd(100)), BudgetValidator.check(usd(0), food))
    }

    @Test
    fun `from 80 percent up to the limit is near the limit`() {
        assertEquals(BudgetStatus.NearLimit(usd(80), usd(100)), BudgetValidator.check(usd(80), food))
        assertEquals(BudgetStatus.NearLimit(usd(100), usd(100)), BudgetValidator.check(usd(100), food))
    }

    @Test
    fun `over the limit is exceeded`() {
        assertEquals(BudgetStatus.Exceeded(Money(10001, "USD"), usd(100)), BudgetValidator.check(Money(10001, "USD"), food))
    }

    @Test
    fun `fraction is spent over limit`() {
        assertEquals(0f, BudgetStatus.NoBudget.fraction, 0f)
        assertEquals(0.5f, BudgetStatus.WithinBudget(usd(50), usd(100)).fraction, 0.0001f)
        assertEquals(0.9f, BudgetStatus.NearLimit(usd(90), usd(100)).fraction, 0.0001f)
        assertEquals(1.5f, BudgetStatus.Exceeded(usd(150), usd(100)).fraction, 0.0001f)
    }

    @Test
    fun `a zero limit counts as full rather than dividing by zero`() {
        assertEquals(1f, BudgetStatus.Exceeded(usd(5), usd(0)).fraction, 0f)
    }
}
