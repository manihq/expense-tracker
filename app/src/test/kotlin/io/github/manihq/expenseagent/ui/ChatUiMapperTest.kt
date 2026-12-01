package io.github.manihq.expenseagent.ui

import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.agent.ToolOutcome
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.domain.SpendingSummary
import io.github.manihq.expenseagent.ui.chat.ChatUiMapper
import io.github.manihq.expenseagent.ui.chat.OutcomeUi
import io.github.manihq.expenseagent.ui.components.BudgetLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ChatUiMapperTest {

    private val today = LocalDate.of(2026, 11, 29)
    private fun usd(dollars: Long) = Money(dollars * 100, "USD")

    @Test
    fun `outcomes become render-ready cards with stable keys`() {
        val lunch = Expense(1, usd(45), Category.FOOD, "Lunch", today)
        val message = ChatMessage(
            id = "m1:reply",
            role = Role.ASSISTANT,
            text = "Logged.",
            createdAt = 1,
            outcomes = listOf(
                ToolOutcome.ExpenseLogged(lunch, BudgetStatus.Exceeded(usd(120), usd(100))),
                ToolOutcome.Rejected("amount missing"),
                ToolOutcome.Summary(SpendingSummary(today, today, usd(60), mapOf(Category.FOOD to usd(45), Category.TRANSPORT to usd(15)), 2)),
            ),
        )

        val ui = ChatUiMapper.message(message, today)

        // Rejected outcomes are explained in the text and produce no card.
        assertEquals(listOf("m1:reply#0", "m1:reply#2"), ui.outcomes.map { it.key })
        val logged = ui.outcomes[0] as OutcomeUi.ExpenseLogged
        assertTrue(logged.subtitle.endsWith("Today"))
        assertEquals(BudgetLevel.OVER, logged.budget!!.level)
        assertTrue(logged.budget!!.label.startsWith("Over budget"))
        val summary = ui.outcomes[1] as OutcomeUi.Summary
        assertEquals(listOf(Category.FOOD, Category.TRANSPORT), summary.top.map { it.category })
        assertEquals(0.75f, summary.top.first().share, 0.001f)
    }

    @Test
    fun `no budget means no budget line`() {
        val coffee = Expense(2, usd(4), Category.FOOD, "Coffee", today.minusDays(1))
        val ui = ChatUiMapper.outcomes("x", listOf(ToolOutcome.ExpenseLogged(coffee, BudgetStatus.NoBudget)), today)
        val card = ui.single() as OutcomeUi.ExpenseLogged
        assertNull(card.budget)
        assertTrue(card.subtitle.endsWith("Yesterday"))
    }
}
