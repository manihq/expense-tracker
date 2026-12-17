package io.github.manihq.expenseagent.agent

import io.github.manihq.expenseagent.core.Json
import io.github.manihq.expenseagent.core.doubleOrNull
import io.github.manihq.expenseagent.core.strOrNull
import io.github.manihq.expenseagent.domain.AmountParser
import io.github.manihq.expenseagent.domain.Budget
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.BudgetValidator
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.ExpenseRepository
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.domain.Period
import io.github.manihq.expenseagent.domain.SpendingSummary
import io.github.manihq.performanceguard.PerformanceGuard
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException

/**
 * The actions the agent can take. Every call is validated here, never trusted from the
 * model: amounts must be positive and sane, dates can't be in the future, categories fall
 * back to OTHER. Invalid calls return [ToolOutcome.Rejected] so the model can correct itself.
 */
class ExpenseTools(
    private val repository: ExpenseRepository,
    private val today: () -> LocalDate,
    private val defaultCurrency: () -> String,
) {
    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            LOG_EXPENSE,
            "Record an expense the user made.",
            schema(
                required = listOf("amount", "category", "note"),
                "amount" to prop("number", "Amount spent, e.g. 45.5"),
                "currency" to prop("string", "ISO 4217 code. Omit to use the user's default."),
                "category" to enumProp(Category.entries.map { it.name }, "Best matching category"),
                "note" to prop("string", "Short description, e.g. 'Lunch with client'"),
                "date" to prop("string", "ISO date (YYYY-MM-DD). Omit for today."),
            ),
        ),
        ToolSpec(
            SET_BUDGET,
            "Set the monthly budget for a category.",
            schema(
                required = listOf("category", "amount"),
                "category" to enumProp(Category.entries.map { it.name }, "Category to budget"),
                "amount" to prop("number", "Monthly limit"),
            ),
        ),
        ToolSpec(
            SPENDING_SUMMARY,
            "Total spending for a period, optionally for one category.",
            schema(
                required = listOf("period"),
                "period" to enumProp(Period.entries.map { it.name }, "TODAY, YESTERDAY, WEEK (this week), LAST_WEEK, MONTH (this month) or LAST_MONTH"),
                "category" to enumProp(Category.entries.map { it.name }, "Optional category filter"),
            ),
        ),
        ToolSpec(UNDO_LAST, "Delete the most recently logged expense.", schema(required = emptyList())),
    )

    /** Runs one tool call. [sourceId] makes logging idempotent when a turn is retried. */
    @PerformanceGuard
    suspend fun execute(name: String, argumentsJson: String, sourceId: String): ToolOutcome {
        val args = try {
            @Suppress("UNCHECKED_CAST")
            Json.parse(argumentsJson.ifBlank { "{}" }) as? Map<String, Any?> ?: return ToolOutcome.Rejected("Arguments must be a JSON object")
        } catch (e: Json.ParseException) {
            return ToolOutcome.Rejected("Arguments are not valid JSON: ${e.message}")
        }
        return when (name) {
            LOG_EXPENSE -> logExpense(args, sourceId)
            SET_BUDGET -> setBudget(args)
            SPENDING_SUMMARY -> summary(Period.from(args.strOrNull("period")), args.strOrNull("category")?.let(Category::from))
            UNDO_LAST -> ToolOutcome.Undone(repository.deleteLatest())
            else -> ToolOutcome.Rejected("Unknown tool '$name'")
        }
    }

    private suspend fun logExpense(args: Map<String, Any?>, sourceId: String): ToolOutcome {
        val currency = (args.strOrNull("currency")?.trim()?.takeIf { it.isNotEmpty() } ?: defaultCurrency()).uppercase()
        if (!Money.isValidCurrency(currency)) return ToolOutcome.Rejected("currency must be an ISO 4217 code such as USD")
        val money = when (val parsed = parseAmount(args, currency)) {
            is AmountResult.Ok -> parsed.money
            is AmountResult.Error -> return ToolOutcome.Rejected(parsed.reason)
        }
        val date = args.strOrNull("date")?.let {
            try {
                LocalDate.parse(it)
            } catch (e: DateTimeParseException) {
                return ToolOutcome.Rejected("date must be YYYY-MM-DD")
            }
        } ?: today()
        if (date.isAfter(today())) return ToolOutcome.Rejected("date can't be in the future")
        val note = args.strOrNull("note")?.trim()?.takeIf { it.isNotEmpty() } ?: "Expense"

        val saved = repository.add(
            Expense(
                amount = money,
                category = Category.from(args.strOrNull("category")),
                note = note.replaceFirstChar { it.uppercase() }.take(80),
                date = date,
                sourceId = sourceId,
            ),
        )
        return ToolOutcome.ExpenseLogged(saved, budgetStatus(saved))
    }

    private sealed interface AmountResult {
        data class Ok(val money: Money) : AmountResult
        data class Error(val reason: String) : AmountResult
    }

    /**
     * Reads `amount` and converts it to minor units. Models sometimes send numbers as strings
     * ("45.50"), so those are accepted too. The positivity check runs on the *rounded* value:
     * 0.001 USD is > 0 but rounds to 0 cents and must not be stored as a zero expense.
     */
    private fun parseAmount(args: Map<String, Any?>, currency: String): AmountResult {
        val amount = args.doubleOrNull("amount")
            ?: args.strOrNull("amount")?.let(AmountParser::parse)?.toDouble()
            ?: return AmountResult.Error("amount is required")
        if (!amount.isFinite() || amount <= 0 || amount > MAX_AMOUNT) {
            return AmountResult.Error("amount must be between 0 and $MAX_AMOUNT")
        }
        val money = Money.of(amount, currency)
        if (money.minor <= 0) return AmountResult.Error("amount is smaller than the smallest unit of $currency")
        return AmountResult.Ok(money)
    }

    private suspend fun budgetStatus(expense: Expense): BudgetStatus {
        val spent = repository.spent(expense.category, YearMonth.from(expense.date), expense.amount.currency)
        return BudgetValidator.check(spent, repository.budget(expense.category))
    }

    private suspend fun setBudget(args: Map<String, Any?>): ToolOutcome {
        val currency = defaultCurrency().uppercase()
        if (!Money.isValidCurrency(currency)) return ToolOutcome.Rejected("the default currency '$currency' is not a valid ISO 4217 code")
        val limit = when (val parsed = parseAmount(args, currency)) {
            is AmountResult.Ok -> parsed.money
            is AmountResult.Error -> return ToolOutcome.Rejected(parsed.reason)
        }
        val category = Category.from(args.strOrNull("category"))
        repository.setBudget(Budget(category, limit))
        return ToolOutcome.BudgetSet(category, limit)
    }

    private suspend fun summary(period: Period, category: Category?): ToolOutcome {
        val range = period.range(today())
        val currency = defaultCurrency()
        val (expenses, others) = repository.expensesBetween(range.start, range.endInclusive)
            .filter { category == null || it.category == category }
            .partition { it.amount.currency == currency }
        // Expenses in other currencies can't be added to the total, but they must not vanish
        // silently either (e.g. after the default currency was changed).
        val otherCurrencies = others.groupBy { it.amount.currency }
            .mapValues { (code, list) -> list.fold(Money.zero(code)) { acc, e -> acc + e.amount } }
        val byCategory = expenses.groupBy { it.category }
            .mapValues { (_, list) -> list.fold(Money.zero(currency)) { acc, e -> acc + e.amount } }
        val total = byCategory.values.fold(Money.zero(currency)) { acc, m -> acc + m }
        return ToolOutcome.Summary(SpendingSummary(range.start, range.endInclusive, total, byCategory, expenses.size, otherCurrencies))
    }

    companion object {
        const val LOG_EXPENSE = "log_expense"
        const val SET_BUDGET = "set_budget"
        const val SPENDING_SUMMARY = "get_spending_summary"
        const val UNDO_LAST = "undo_last_expense"
        const val MAX_AMOUNT = 1_000_000.0

        private fun prop(type: String, description: String) = mapOf("type" to type, "description" to description)
        private fun enumProp(values: List<String>, description: String) =
            mapOf("type" to "string", "enum" to values, "description" to description)

        private fun schema(required: List<String>, vararg properties: Pair<String, Map<String, Any?>>) = mapOf(
            "type" to "object",
            "properties" to linkedMapOf(*properties),
            "required" to required,
        )
    }
}

/** Compact JSON the model reads after a tool call. */
fun ToolOutcome.toJson(): String = Json.write(
    when (this) {
        is ToolOutcome.ExpenseLogged -> mapOf(
            "status" to "logged",
            "id" to expense.id,
            "amount" to expense.amount.decimal.toPlainString(),
            "currency" to expense.amount.currency,
            "category" to expense.category.name,
            "note" to expense.note,
            "date" to expense.date.toString(),
            "budget" to budget.describe(),
        )
        is ToolOutcome.BudgetSet -> mapOf("status" to "budget_set", "category" to category.name, "monthly_limit" to limit.decimal.toPlainString())
        is ToolOutcome.Summary -> mapOf(
            "status" to "ok",
            "from" to summary.from.toString(),
            "to" to summary.to.toString(),
            "total" to summary.total.decimal.toPlainString(),
            "currency" to summary.total.currency,
            "count" to summary.count,
            "by_category" to summary.byCategory.entries.associate { (c, m) -> c.name to m.decimal.toPlainString() },
            "not_included_other_currencies" to summary.otherCurrencies.values.associate { it.currency to it.decimal.toPlainString() },
        )
        is ToolOutcome.Undone -> if (expense == null) mapOf("status" to "nothing_to_undo") else mapOf("status" to "deleted", "note" to expense.note)
        is ToolOutcome.Rejected -> mapOf("status" to "error", "reason" to reason)
    },
    indent = false,
)

fun BudgetStatus.describe(): String = when (this) {
    BudgetStatus.NoBudget -> "no budget set"
    is BudgetStatus.CurrencyMismatch ->
        "budget is set in ${limit.currency} (${limit.decimal.toPlainString()}) but this expense is in $spentCurrency, so it was not checked against the budget"
    is BudgetStatus.WithinBudget -> "within budget: ${spent.decimal.toPlainString()} of ${limit.decimal.toPlainString()}"
    is BudgetStatus.NearLimit -> "near limit: ${spent.decimal.toPlainString()} of ${limit.decimal.toPlainString()}"
    is BudgetStatus.Exceeded -> "over budget: ${spent.decimal.toPlainString()} of ${limit.decimal.toPlainString()}"
}
