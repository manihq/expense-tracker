package io.github.manihq.expenseagent.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** An amount in minor units (cents) plus an ISO-4217 currency. Never a floating-point value. */
data class Money(val minor: Long, val currency: String) : Comparable<Money> {

    operator fun plus(other: Money): Money {
        require(other.currency == currency) { "Currency mismatch: $currency vs ${other.currency}" }
        return Money(minor + other.minor, currency)
    }

    operator fun minus(other: Money): Money = plus(other.copy(minor = -other.minor))

    override fun compareTo(other: Money): Int = minor.compareTo(other.minor)

    val decimal: BigDecimal get() = BigDecimal.valueOf(minor, fractionDigits(currency))

    fun format(locale: Locale = Locale.getDefault()): String {
        val format = NumberFormat.getCurrencyInstance(locale)
        runCatching { format.currency = Currency.getInstance(currency) }
        format.maximumFractionDigits = fractionDigits(currency)
        // Drop the decimals only for whole amounts. Checking `minor % 100` was wrong for currencies
        // with 0 or 3 decimals (1.500 KWD rendered as "KWD 1.5").
        format.minimumFractionDigits = if (decimal.remainder(BigDecimal.ONE).signum() == 0) 0 else fractionDigits(currency)
        return format.format(decimal)
    }

    companion object {
        fun zero(currency: String) = Money(0, currency)

        fun of(amount: BigDecimal, currency: String): Money =
            Money(amount.setScale(fractionDigits(currency), RoundingMode.HALF_UP).unscaledValue().toLong(), currency)

        fun of(amount: Double, currency: String): Money = of(BigDecimal.valueOf(amount), currency)

        /** True for a real ISO 4217 code such as "USD" (upper case, three letters). */
        fun isValidCurrency(code: String): Boolean =
            code.length == 3 && code.all { it in 'A'..'Z' } && runCatching { Currency.getInstance(code) }.isSuccess

        fun fractionDigits(currency: String): Int =
            runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
    }
}
