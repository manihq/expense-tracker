package io.github.manihq.expenseagent.agent

import io.github.manihq.expenseagent.core.Json
import io.github.manihq.expenseagent.core.doubleOrNull
import io.github.manihq.expenseagent.core.longOrNull
import io.github.manihq.expenseagent.core.strOrNull
import io.github.manihq.expenseagent.domain.AmountParser
import io.github.manihq.expenseagent.domain.Budget
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.BudgetValidator
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.ExpenseRepository
import io.github.manihq.expenseagent.domain.ExpenseRules
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.domain.Period
import io.github.manihq.expenseagent.domain.SpendingSummary
import io.github.manihq.performanceguard.PerformanceGuard
import java.math.BigDecimal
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
                "period" to enumProp(Period.entries.map { it.name }, "TODAY, WEEK or MONTH"),
                "category" to enumProp(Category.entries.map { it.name }, "Optional category filter"),
            ),
        ),
        ToolSpec(UNDO_LAST, "Delete the most recently logged expense.", schema(required = emptyList())),
        ToolSpec(
            EDIT_EXPENSE,
            "Change an expense the user logged earlier. Identify it by id, or by words from its note " +
                "(match) and optionally the day it was logged for (on_date). Only pass the fields that change. " +
                "If several expenses match, the result lists them: ask the user which one, then call again with its id.",
            schema(
                emptyList(),
                *lookupProps(),
                "amount" to prop("number", "New amount"),
                "currency" to prop("string", "New ISO 4217 currency code"),
                "category" to enumProp(Category.entries.map { it.name }, "New category"),
                "note" to prop("string", "New description"),
                "date" to prop("string", "New ISO date (YYYY-MM-DD)"),
            ),
        ),
        ToolSpec(
            DELETE_EXPENSE,
            "Delete one expense, e.g. \"remove yesterday's uber\". Identify it by id, or by words from its note " +
                "(match) and optionally its day (on_date). If several match, ask the user which one, then call again with its id.",
            schema(emptyList(), *lookupProps()),
        ),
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
            EDIT_EXPENSE -> editExpense(args)
            DELETE_EXPENSE -> deleteExpense(args)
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
        val date = when (val parsed = parseDate(args, "date")) {
            is DateResult.Ok -> parsed.date ?: today()
            is DateResult.Error -> return ToolOutcome.Rejected(parsed.reason)
        }
        ExpenseRules.dateError(date, today())?.let { return ToolOutcome.Rejected(it) }

        val saved = repository.add(
            Expense(
                amount = money,
                category = Category.from(args.strOrNull("category")),
                note = ExpenseRules.note(args.strOrNull("note")),
                date = date,
                sourceId = sourceId,
            ),
        )
        return ToolOutcome.ExpenseLogged(saved, budgetStatus(saved))
    }

    private suspend fun editExpense(args: Map<String, Any?>): ToolOutcome {
        val before = when (val found = find(args)) {
            is Lookup.Found -> found.expense
            is Lookup.Error -> return ToolOutcome.Rejected(found.reason)
        }
        val changes = CHANGE_KEYS.filter { args[it] != null }
        if (changes.isEmpty()) return ToolOutcome.Rejected("nothing to change: pass amount, currency, category, note or date")

        val currency = args.strOrNull("currency")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: before.amount.currency
        if (!Money.isValidCurrency(currency)) return ToolOutcome.Rejected("currency must be an ISO 4217 code such as USD")
        val amount = if (args["amount"] != null) {
            when (val parsed = parseAmount(args, currency)) {
                is AmountResult.Ok -> parsed.money
                is AmountResult.Error -> return ToolOutcome.Rejected(parsed.reason)
            }
        } else if (currency != before.amount.currency) {
            // Only the currency changed: keep the number, rescaled to the new currency's minor units.
            when (val checked = ExpenseRules.amount(before.amount.decimal, currency)) {
                is ExpenseRules.AmountCheck.Ok -> checked.money
                is ExpenseRules.AmountCheck.Error -> return ToolOutcome.Rejected(checked.reason)
            }
        } else {
            before.amount
        }
        val date = when (val parsed = parseDate(args, "date")) {
            is DateResult.Ok -> parsed.date ?: before.date
            is DateResult.Error -> return ToolOutcome.Rejected(parsed.reason)
        }
        ExpenseRules.dateError(date, today())?.let { return ToolOutcome.Rejected(it) }

        val edited = before.copy(
            amount = amount,
            category = args.strOrNull("category")?.let(Category::from) ?: before.category,
            note = args.strOrNull("note")?.takeIf { it.isNotBlank() }?.let { ExpenseRules.note(it) } ?: before.note,
            date = date,
        )
        val saved = repository.update(edited) ?: return ToolOutcome.Rejected("expense ${before.id} no longer exists")
        return ToolOutcome.Edited(before, saved, budgetStatus(saved))
    }

    private suspend fun deleteExpense(args: Map<String, Any?>): ToolOutcome {
        val target = when (val found = find(args)) {
            is Lookup.Found -> found.expense
            is Lookup.Error -> return ToolOutcome.Rejected(found.reason)
        }
        val deleted = repository.delete(target.id) ?: return ToolOutcome.Rejected("expense ${target.id} was already deleted")
        return ToolOutcome.Deleted(deleted)
    }

    private sealed interface Lookup {
        data class Found(val expense: Expense) : Lookup
        data class Error(val reason: String) : Lookup
    }

    /**
     * Resolves the expense a call refers to: by `id`, or by `match` (words that must all appear
     * in the note or name the category) within `on_date`, or within the last [SEARCH_DAYS] days.
     * More than one match is an error that lists the candidates, so the model asks the user
     * instead of picking one.
     */
    private suspend fun find(args: Map<String, Any?>): Lookup {
        val id = args.longOrNull("id") ?: args.strOrNull("id")?.trim()?.removePrefix("#")?.toLongOrNull()
        if (id != null) return repository.expense(id)?.let { Lookup.Found(it) } ?: Lookup.Error("there is no expense with id $id")

        var onDate = when (val parsed = parseDate(args, "on_date")) {
            is DateResult.Ok -> parsed.date
            is DateResult.Error -> return Lookup.Error(parsed.reason.replace("date", "on_date"))
        }
        val words = args.strOrNull("match").orEmpty().lowercase()
            .replace("'s", " ")
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() && it !in MATCH_STOP_WORDS }
            .toMutableList()
        // "yesterday's uber" as the match text: read the day from it.
        if (onDate == null && words.remove("yesterday")) onDate = today().minusDays(1)
        if (onDate == null && words.remove("today")) onDate = today()
        words.removeAll { it == "yesterday" || it == "today" }
        if (words.isEmpty() && onDate == null) return Lookup.Error("give the expense's id, or words from its note in match")

        val from = onDate ?: today().minusDays(SEARCH_DAYS)
        val to = onDate ?: today()
        val candidates = repository.expensesBetween(from, to)
            .filter { e -> words.all { w -> w in e.note.lowercase() || w == e.category.name.lowercase() || e.category.label.lowercase().split(" ").contains(w) } }
            .sortedWith(compareByDescending<Expense> { it.date }.thenByDescending { it.id })
        return when (candidates.size) {
            0 -> Lookup.Error("no expense matches" + (if (words.isEmpty()) "" else " '${words.joinToString(" ")}'") + (onDate?.let { " on $it" } ?: " in the last $SEARCH_DAYS days"))
            1 -> Lookup.Found(candidates.single())
            else -> Lookup.Error(
                "${candidates.size} expenses match: " +
                    candidates.take(MAX_CANDIDATES).joinToString("; ") { e ->
                        "id ${e.id} '${e.note}' ${e.amount.decimal.toPlainString()} ${e.amount.currency} on ${e.date}"
                    } +
                    (if (candidates.size > MAX_CANDIDATES) "; …" else "") +
                    ". Ask the user which one, then call again with its id",
            )
        }
    }

    private sealed interface DateResult {
        data class Ok(val date: LocalDate?) : DateResult
        data class Error(val reason: String) : DateResult
    }

    private fun parseDate(args: Map<String, Any?>, key: String): DateResult {
        val raw = args.strOrNull(key)?.trim()?.takeIf { it.isNotEmpty() } ?: return DateResult.Ok(null)
        return try {
            DateResult.Ok(LocalDate.parse(raw))
        } catch (e: DateTimeParseException) {
            DateResult.Error("date must be YYYY-MM-DD")
        }
    }

    private sealed interface AmountResult {
        data class Ok(val money: Money) : AmountResult
        data class Error(val reason: String) : AmountResult
    }

    /**
     * Reads `amount` and converts it to minor units. Models sometimes send numbers as strings
     * ("45.50"), so those are accepted too. Range and rounding rules live in [ExpenseRules].
     */
    private fun parseAmount(args: Map<String, Any?>, currency: String): AmountResult {
        val amount = args.doubleOrNull("amount")
            ?: args.strOrNull("amount")?.let(AmountParser::parse)?.toDouble()
            ?: return AmountResult.Error("amount is required")
        if (!amount.isFinite()) return AmountResult.Error("amount must be between 0 and $MAX_AMOUNT")
        return when (val checked = ExpenseRules.amount(BigDecimal.valueOf(amount), currency)) {
            is ExpenseRules.AmountCheck.Ok -> AmountResult.Ok(checked.money)
            is ExpenseRules.AmountCheck.Error -> AmountResult.Error(checked.reason)
        }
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
        const val EDIT_EXPENSE = "edit_expense"
        const val DELETE_EXPENSE = "delete_expense"
        const val MAX_AMOUNT = ExpenseRules.MAX_AMOUNT

        /** How far back a lookup by description searches when no on_date is given. */
        const val SEARCH_DAYS = 90L
        private const val MAX_CANDIDATES = 5
        private val CHANGE_KEYS = listOf("amount", "currency", "category", "note", "date")
        private val MATCH_STOP_WORDS = setOf("the", "my", "a", "an", "for", "on", "of", "expense", "entry", "one", "that", "last")

        private fun lookupProps() = arrayOf<Pair<String, Map<String, Any?>>>(
            "id" to prop("integer", "Expense id, if known (e.g. from an earlier result)"),
            "match" to prop("string", "Words from the expense's note or its category, e.g. 'uber'"),
            "on_date" to prop("string", "ISO date (YYYY-MM-DD) the expense is logged for, to narrow the match"),
        )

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
        is ToolOutcome.Deleted -> mapOf("status" to "deleted", "expense" to expense.toJsonMap())
        is ToolOutcome.Edited -> mapOf(
            "status" to "edited",
            "before" to before.toJsonMap(),
            "after" to after.toJsonMap(),
            "budget" to budget.describe(),
        )
        is ToolOutcome.Rejected -> mapOf("status" to "error", "reason" to reason)
    },
    indent = false,
)

private fun Expense.toJsonMap() = mapOf(
    "id" to id,
    "amount" to amount.decimal.toPlainString(),
    "currency" to amount.currency,
    "category" to category.name,
    "note" to note,
    "date" to date.toString(),
)

fun BudgetStatus.describe(): String = when (this) {
    BudgetStatus.NoBudget -> "no budget set"
    is BudgetStatus.CurrencyMismatch ->
        "budget is set in ${limit.currency} (${limit.decimal.toPlainString()}) but this expense is in $spentCurrency, so it was not checked against the budget"
    is BudgetStatus.WithinBudget -> "within budget: ${spent.decimal.toPlainString()} of ${limit.decimal.toPlainString()}"
    is BudgetStatus.NearLimit -> "near limit: ${spent.decimal.toPlainString()} of ${limit.decimal.toPlainString()}"
    is BudgetStatus.Exceeded -> "over budget: ${spent.decimal.toPlainString()} of ${limit.decimal.toPlainString()}"
}
