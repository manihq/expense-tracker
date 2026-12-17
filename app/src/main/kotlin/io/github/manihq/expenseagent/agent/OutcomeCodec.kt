package io.github.manihq.expenseagent.agent

import io.github.manihq.expenseagent.core.Json
import io.github.manihq.expenseagent.core.long
import io.github.manihq.expenseagent.core.obj
import io.github.manihq.expenseagent.core.str
import io.github.manihq.expenseagent.core.strOrNull
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.domain.SpendingSummary
import io.github.manihq.performanceguard.PerformanceGuard
import java.time.LocalDate

/** Stores tool outcomes with their chat message, so result cards survive restarts. */
object OutcomeCodec {

    @PerformanceGuard
    fun encode(outcomes: List<ToolOutcome>): String = Json.write(outcomes.map(::encodeOne), indent = false)

    @PerformanceGuard
    fun decode(json: String): List<ToolOutcome> = runCatching {
        (Json.parse(json) as? List<*>).orEmpty().mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            (item as? Map<String, Any?>)?.let(::decodeOne)
        }
    }.getOrDefault(emptyList())

    private fun encodeOne(o: ToolOutcome): Map<String, Any?> = when (o) {
        is ToolOutcome.ExpenseLogged -> mapOf("type" to "logged", "expense" to expense(o.expense), "budget" to budget(o.budget))
        is ToolOutcome.BudgetSet -> mapOf("type" to "budget", "category" to o.category.name, "limit" to money(o.limit))
        is ToolOutcome.Summary -> mapOf(
            "type" to "summary",
            "from" to o.summary.from.toString(),
            "to" to o.summary.to.toString(),
            "total" to money(o.summary.total),
            "count" to o.summary.count,
            "by" to o.summary.byCategory.entries.associate { (c, m) -> c.name to m.minor },
            "other" to o.summary.otherCurrencies.values.associate { it.currency to it.minor },
        )
        is ToolOutcome.Undone -> mapOf("type" to "undone", "expense" to o.expense?.let(::expense))
        is ToolOutcome.Deleted -> mapOf("type" to "deleted", "expense" to expense(o.expense))
        is ToolOutcome.Edited -> mapOf(
            "type" to "edited",
            "before" to expense(o.before),
            "after" to expense(o.after),
            "budget" to budget(o.budget),
        )
        is ToolOutcome.Rejected -> mapOf("type" to "rejected", "reason" to o.reason)
    }

    private fun decodeOne(m: Map<String, Any?>): ToolOutcome? = when (m.strOrNull("type")) {
        "logged" -> ToolOutcome.ExpenseLogged(expense(m.obj("expense")), budget(m.obj("budget")))
        "budget" -> ToolOutcome.BudgetSet(Category.from(m.strOrNull("category")), money(m.obj("limit")))
        "summary" -> {
            val total = money(m.obj("total"))
            ToolOutcome.Summary(
                SpendingSummary(
                    from = LocalDate.parse(m.str("from")),
                    to = LocalDate.parse(m.str("to")),
                    total = total,
                    byCategory = m.obj("by").entries.associate { (k, v) -> Category.from(k) to Money((v as Number).toLong(), total.currency) },
                    count = m.long("count").toInt(),
                    otherCurrencies = m.obj("other").entries.associate { (k, v) -> k to Money((v as Number).toLong(), k) },
                ),
            )
        }
        "undone" -> ToolOutcome.Undone(m.obj("expense").takeIf { it.isNotEmpty() }?.let(::expense))
        "deleted" -> ToolOutcome.Deleted(expense(m.obj("expense")))
        "edited" -> ToolOutcome.Edited(expense(m.obj("before")), expense(m.obj("after")), budget(m.obj("budget")))
        "rejected" -> ToolOutcome.Rejected(m.strOrNull("reason").orEmpty())
        else -> null
    }

    private fun money(m: Money) = mapOf("minor" to m.minor, "currency" to m.currency)
    private fun money(m: Map<String, Any?>) = Money(m.long("minor"), m.strOrNull("currency") ?: "USD")

    private fun expense(e: Expense) = mapOf(
        "id" to e.id, "amount" to money(e.amount), "category" to e.category.name,
        "note" to e.note, "date" to e.date.toString(), "source" to e.sourceId,
    )

    private fun expense(m: Map<String, Any?>) = Expense(
        id = m.long("id"),
        amount = money(m.obj("amount")),
        category = Category.from(m.strOrNull("category")),
        note = m.strOrNull("note").orEmpty(),
        date = LocalDate.parse(m.str("date")),
        sourceId = m.strOrNull("source"),
    )

    private fun budget(b: BudgetStatus): Map<String, Any?> = when (b) {
        BudgetStatus.NoBudget -> mapOf("state" to "none")
        is BudgetStatus.CurrencyMismatch -> mapOf("state" to "mismatch", "limit" to money(b.limit), "spent_currency" to b.spentCurrency)
        is BudgetStatus.WithinBudget -> mapOf("state" to "within", "spent" to money(b.spent), "limit" to money(b.limit))
        is BudgetStatus.NearLimit -> mapOf("state" to "near", "spent" to money(b.spent), "limit" to money(b.limit))
        is BudgetStatus.Exceeded -> mapOf("state" to "exceeded", "spent" to money(b.spent), "limit" to money(b.limit))
    }

    private fun budget(m: Map<String, Any?>): BudgetStatus {
        val spent = money(m.obj("spent"))
        val limit = money(m.obj("limit"))
        return when (m.strOrNull("state")) {
            "within" -> BudgetStatus.WithinBudget(spent, limit)
            "near" -> BudgetStatus.NearLimit(spent, limit)
            "exceeded" -> BudgetStatus.Exceeded(spent, limit)
            "mismatch" -> BudgetStatus.CurrencyMismatch(limit, m.strOrNull("spent_currency") ?: spent.currency)
            else -> BudgetStatus.NoBudget
        }
    }
}
