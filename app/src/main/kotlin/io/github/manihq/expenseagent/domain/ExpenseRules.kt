package io.github.manihq.expenseagent.domain

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Validation shared by every path that writes an expense: the agent's tools and the edit sheet
 * in Overview. Keeping it in one place means a hand edit can't store something the agent
 * would have rejected (a zero amount, a future date, an invalid currency).
 */
object ExpenseRules {
    const val MAX_AMOUNT = 1_000_000.0
    const val MAX_NOTE_LENGTH = 80

    sealed interface AmountCheck {
        data class Ok(val money: Money) : AmountCheck
        data class Error(val reason: String) : AmountCheck
    }

    /**
     * The positivity check runs on the *rounded* value: 0.001 USD is > 0 but rounds to 0 cents
     * and must not be stored as a zero expense.
     */
    fun amount(value: BigDecimal, currency: String): AmountCheck {
        if (!Money.isValidCurrency(currency)) return AmountCheck.Error("currency must be an ISO 4217 code such as USD")
        if (value.signum() <= 0 || value > BigDecimal.valueOf(MAX_AMOUNT)) {
            return AmountCheck.Error("amount must be between 0 and $MAX_AMOUNT")
        }
        val money = Money.of(value, currency)
        if (money.minor <= 0) return AmountCheck.Error("amount is smaller than the smallest unit of $currency")
        return AmountCheck.Ok(money)
    }

    /** Null when [date] is allowed, otherwise the reason. */
    fun dateError(date: LocalDate, today: LocalDate): String? =
        if (date.isAfter(today)) "date can't be in the future" else null

    /** Trims, capitalises and shortens a note; blank notes become [fallback]. */
    fun note(raw: String?, fallback: String = "Expense"): String =
        (raw?.trim()?.takeIf { it.isNotEmpty() } ?: fallback).replaceFirstChar { it.uppercase() }.take(MAX_NOTE_LENGTH)
}
