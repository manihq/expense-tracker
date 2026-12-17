package io.github.manihq.expenseagent.domain

import java.time.LocalDate
import java.time.YearMonth

data class Expense(
    val id: Long = 0,
    val amount: Money,
    val category: Category,
    val note: String,
    val date: LocalDate,
    /** Identifies the agent action that created it, so replaying a turn never logs it twice. */
    val sourceId: String? = null,
)

data class Budget(val category: Category, val monthlyLimit: Money)

/** Where an expense leaves its category's monthly budget. */
sealed interface BudgetStatus {
    data object NoBudget : BudgetStatus

    /**
     * The category has a budget, but in another currency than the spending (for example after
     * the default currency was changed), so the two can't be compared.
     */
    data class CurrencyMismatch(val limit: Money, val spentCurrency: String) : BudgetStatus
    data class WithinBudget(val spent: Money, val limit: Money) : BudgetStatus
    data class NearLimit(val spent: Money, val limit: Money) : BudgetStatus
    data class Exceeded(val spent: Money, val limit: Money) : BudgetStatus
}

val BudgetStatus.fraction: Float
    get() = when (this) {
        BudgetStatus.NoBudget -> 0f
        is BudgetStatus.CurrencyMismatch -> 0f
        is BudgetStatus.WithinBudget -> ratio(spent, limit)
        is BudgetStatus.NearLimit -> ratio(spent, limit)
        is BudgetStatus.Exceeded -> ratio(spent, limit)
    }

private fun ratio(spent: Money, limit: Money): Float = if (limit.minor <= 0) 1f else spent.minor.toFloat() / limit.minor

data class SpendingSummary(
    val from: LocalDate,
    val to: LocalDate,
    val total: Money,
    val byCategory: Map<Category, Money>,
    val count: Int,
    /** Spending in the same period in other currencies, which [total] can't include. Keyed by currency. */
    val otherCurrencies: Map<String, Money> = emptyMap(),
)

enum class Period(val label: String) {
    TODAY("today"),
    YESTERDAY("yesterday"),
    WEEK("this week"),
    LAST_WEEK("last week"),
    MONTH("this month"),
    LAST_MONTH("last month");

    /** The dates the period covers. Weeks start on Monday; past periods are complete. */
    fun range(today: LocalDate): ClosedRange<LocalDate> = when (this) {
        TODAY -> today..today
        YESTERDAY -> today.minusDays(1).let { it..it }
        WEEK -> startOfWeek(today)..today
        LAST_WEEK -> startOfWeek(today).minusWeeks(1).let { it..it.plusDays(6) }
        MONTH -> YearMonth.from(today).atDay(1)..today
        LAST_MONTH -> YearMonth.from(today).minusMonths(1).let { it.atDay(1)..it.atEndOfMonth() }
    }

    companion object {
        fun from(value: String?): Period = entries.firstOrNull { it.name.equals(value, true) || it.label.equals(value, true) } ?: MONTH

        private fun startOfWeek(day: LocalDate): LocalDate = day.minusDays((day.dayOfWeek.value - 1).toLong())
    }
}
