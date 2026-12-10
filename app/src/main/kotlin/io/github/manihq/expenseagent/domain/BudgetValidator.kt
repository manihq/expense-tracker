package io.github.manihq.expenseagent.domain

/** Classifies month-to-date spending against a category budget. */
object BudgetValidator {
    const val NEAR_LIMIT = 0.8

    fun check(spentIncludingNew: Money, budget: Budget?): BudgetStatus {
        if (budget == null) return BudgetStatus.NoBudget
        if (budget.monthlyLimit.currency != spentIncludingNew.currency) {
            return BudgetStatus.CurrencyMismatch(budget.monthlyLimit, spentIncludingNew.currency)
        }
        val limit = budget.monthlyLimit
        return when {
            spentIncludingNew > limit -> BudgetStatus.Exceeded(spentIncludingNew, limit)
            spentIncludingNew.minor >= limit.minor * NEAR_LIMIT -> BudgetStatus.NearLimit(spentIncludingNew, limit)
            else -> BudgetStatus.WithinBudget(spentIncludingNew, limit)
        }
    }
}
