package io.github.manihq.expenseagent.agent

import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.domain.SpendingSummary

enum class Role { USER, ASSISTANT }

/** One bubble in the conversation. Assistant messages can carry the records the agent created. */
data class ChatMessage(
    val id: String,
    val role: Role,
    val text: String,
    val createdAt: Long,
    val outcomes: List<ToolOutcome> = emptyList(),
    /** False while the reply is still streaming or if the app stopped before it finished. */
    val complete: Boolean = true,
)

/** What a tool call did, shown as a card in the chat and returned to the model as JSON. */
sealed interface ToolOutcome {
    data class ExpenseLogged(val expense: Expense, val budget: BudgetStatus) : ToolOutcome
    data class BudgetSet(val category: Category, val limit: Money) : ToolOutcome
    data class Summary(val summary: SpendingSummary) : ToolOutcome
    data class Undone(val expense: Expense?) : ToolOutcome
    data class Deleted(val expense: Expense) : ToolOutcome

    /** [budget] is the category's month-to-date status after the edit. */
    data class Edited(val before: Expense, val after: Expense, val budget: BudgetStatus) : ToolOutcome
    data class Rejected(val reason: String) : ToolOutcome
}

/** Events a single agent turn emits, in order, while it runs. */
sealed interface AgentEvent {
    data class TextDelta(val text: String) : AgentEvent
    data class ToolStarted(val name: String) : AgentEvent
    data class ToolFinished(val outcome: ToolOutcome) : AgentEvent
    data class Completed(val text: String, val outcomes: List<ToolOutcome>) : AgentEvent
    data class Failed(val message: String, val outcomes: List<ToolOutcome>) : AgentEvent
}
