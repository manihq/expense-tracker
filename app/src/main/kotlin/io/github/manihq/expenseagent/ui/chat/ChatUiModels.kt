package io.github.manihq.expenseagent.ui.chat

import androidx.compose.runtime.Immutable
import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.agent.ToolOutcome
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.fraction
import io.github.manihq.expenseagent.ui.components.BudgetLevel
import io.github.manihq.expenseagent.ui.components.friendlyDate
import io.github.manihq.expenseagent.ui.components.level
import io.github.manihq.performanceguard.PerformanceGuard
import java.time.LocalDate

/**
 * Render-ready chat bubble. Everything Compose needs is pre-computed (formatted amounts,
 * dates, progress fractions), so recomposing a bubble is just layout, and the class is
 * @Immutable so unchanged bubbles are skipped entirely.
 */
@Immutable
data class ChatMessageUi(
    val id: String,
    val role: Role,
    val text: String,
    val complete: Boolean,
    /** True only for the reply that is currently streaming in. */
    val streaming: Boolean = false,
    val outcomes: List<OutcomeUi> = emptyList(),
)

@Immutable
sealed interface OutcomeUi {
    val key: String

    @Immutable
    data class ExpenseLogged(
        override val key: String,
        val category: Category,
        val title: String,
        val subtitle: String,
        val amountText: String,
        val budget: BudgetLineUi?,
    ) : OutcomeUi

    @Immutable
    data class BudgetSet(override val key: String, val category: Category, val title: String, val amountText: String) : OutcomeUi

    @Immutable
    data class Summary(
        override val key: String,
        val totalText: String,
        val top: List<SummaryRowUi>,
        /** e.g. "Not included: €20 in other currencies"; null when everything is in the total. */
        val otherCurrenciesText: String? = null,
    ) : OutcomeUi

    @Immutable
    data class Undone(override val key: String, val category: Category, val text: String, val amountText: String) : OutcomeUi
}

@Immutable
data class BudgetLineUi(val label: String, val fraction: Float, val level: BudgetLevel)

@Immutable
data class SummaryRowUi(val category: Category, val amountText: String, val share: Float)

/**
 * Pure ChatMessage → UI mapping. Uses `NumberFormat` and date formatting, so callers run it on
 * the Default dispatcher (see ChatViewModel), never inside composition.
 */
object ChatUiMapper {

    @PerformanceGuard
    fun message(message: ChatMessage, today: LocalDate, streaming: Boolean = false) = ChatMessageUi(
        id = message.id,
        role = message.role,
        text = message.text,
        complete = message.complete,
        streaming = streaming,
        outcomes = outcomes(message.id, message.outcomes, today),
    )

    fun outcomes(messageId: String, outcomes: List<ToolOutcome>, today: LocalDate): List<OutcomeUi> =
        outcomes.mapIndexedNotNull { index, outcome -> outcome(messageId + "#" + index, outcome, today) }

    private fun outcome(key: String, outcome: ToolOutcome, today: LocalDate): OutcomeUi? = when (outcome) {
        is ToolOutcome.ExpenseLogged -> {
            val e = outcome.expense
            OutcomeUi.ExpenseLogged(
                key = key,
                category = e.category,
                title = e.note,
                subtitle = "${e.category.label} · ${friendlyDate(e.date, today)}",
                amountText = e.amount.format(),
                budget = budgetLine(outcome.budget),
            )
        }
        is ToolOutcome.BudgetSet -> OutcomeUi.BudgetSet(key, outcome.category, "${outcome.category.label} budget", outcome.limit.format())
        is ToolOutcome.Summary -> {
            val s = outcome.summary
            val total = s.total.minor.coerceAtLeast(1)
            OutcomeUi.Summary(
                key = key,
                totalText = s.total.format(),
                top = s.byCategory.entries
                    .sortedByDescending { it.value.minor }
                    .take(3)
                    .map { (category, amount) -> SummaryRowUi(category, amount.format(), amount.minor.toFloat() / total) },
                otherCurrenciesText = s.otherCurrencies.values
                    .takeIf { it.isNotEmpty() }
                    ?.joinToString(prefix = "Not included (other currencies): ") { it.format() },
            )
        }
        is ToolOutcome.Undone -> outcome.expense?.let { e -> OutcomeUi.Undone(key, e.category, "Removed ${e.note}", e.amount.format()) }
        is ToolOutcome.Deleted -> outcome.expense.let { e -> OutcomeUi.Undone(key, e.category, "Removed ${e.note}", e.amount.format()) }
        is ToolOutcome.Edited -> {
            val e = outcome.after
            OutcomeUi.ExpenseLogged(
                key = key,
                category = e.category,
                title = e.note,
                subtitle = "Updated · ${e.category.label} · ${friendlyDate(e.date, today)}",
                amountText = e.amount.format(),
                budget = budgetLine(outcome.budget),
            )
        }
        is ToolOutcome.Rejected -> null // the reply text already explains it
    }

    private fun budgetLine(status: BudgetStatus): BudgetLineUi? {
        val (spent, limit) = when (status) {
            is BudgetStatus.WithinBudget -> status.spent to status.limit
            is BudgetStatus.NearLimit -> status.spent to status.limit
            is BudgetStatus.Exceeded -> status.spent to status.limit
            BudgetStatus.NoBudget -> return null
            is BudgetStatus.CurrencyMismatch ->
                return BudgetLineUi("Budget is in ${status.limit.currency} (${status.limit.format()}) · not compared", 0f, BudgetLevel.NONE)
        }
        val label = when (status) {
            is BudgetStatus.Exceeded -> "Over budget · ${spent.format()} of ${limit.format()}"
            is BudgetStatus.NearLimit -> "Almost there · ${spent.format()} of ${limit.format()}"
            else -> "${spent.format()} of ${limit.format()} this month"
        }
        return BudgetLineUi(label, status.fraction, status.level)
    }
}
