package io.github.manihq.expenseagent.ui

import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.ui.components.BudgetLevel
import io.github.manihq.expenseagent.ui.components.friendlyDate
import io.github.manihq.expenseagent.ui.components.level
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** The pure (non-composable) helpers in Components.kt. */
class ComponentsTest {

    private val today = LocalDate.of(2026, 12, 1)
    private lateinit var originalLocale: Locale

    @Before fun setUp() {
        originalLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After fun tearDown() = Locale.setDefault(originalLocale)

    @Test
    fun `budget status maps to a colour level`() {
        val m = Money(100, "USD")
        assertEquals(BudgetLevel.NONE, BudgetStatus.NoBudget.level)
        assertEquals(BudgetLevel.OK, BudgetStatus.WithinBudget(m, m).level)
        assertEquals(BudgetLevel.NEAR, BudgetStatus.NearLimit(m, m).level)
        assertEquals(BudgetLevel.OVER, BudgetStatus.Exceeded(m, m).level)
    }

    @Test
    fun `recent dates read naturally`() {
        assertEquals("Today", friendlyDate(today, today))
        assertEquals("Yesterday", friendlyDate(today.minusDays(1), today))
    }

    @Test
    fun `older dates show the weekday this year and the year otherwise`() {
        assertEquals("Fri, 20 Nov", friendlyDate(LocalDate.of(2026, 11, 20), today))
        assertEquals("31 Dec 2025", friendlyDate(LocalDate.of(2025, 12, 31), today))
    }
}
