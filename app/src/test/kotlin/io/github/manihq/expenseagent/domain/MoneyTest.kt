package io.github.manihq.expenseagent.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.Locale

class MoneyTest {

    @Test
    fun `adds and subtracts amounts in the same currency`() {
        val a = Money(1250, "USD")
        val b = Money(250, "USD")

        assertEquals(Money(1500, "USD"), a + b)
        assertEquals(Money(1000, "USD"), a - b)
        assertEquals(Money(-1000, "USD"), b - a)
    }

    @Test
    fun `refuses to mix currencies`() {
        assertThrows(IllegalArgumentException::class.java) { Money(100, "USD") + Money(100, "EUR") }
        assertThrows(IllegalArgumentException::class.java) { Money(100, "USD") - Money(100, "EUR") }
    }

    @Test
    fun `compares by amount`() {
        assertTrue(Money(500, "USD") > Money(499, "USD"))
        assertTrue(Money(0, "USD") < Money(1, "USD"))
        assertEquals(0, Money(42, "USD").compareTo(Money(42, "USD")))
    }

    @Test
    fun `zero has no minor units`() {
        assertEquals(Money(0, "INR"), Money.zero("INR"))
    }

    @Test
    fun `converts decimals to minor units with half-up rounding`() {
        assertEquals(Money(1235, "USD"), Money.of(BigDecimal("12.345"), "USD"))
        assertEquals(Money(1234, "USD"), Money.of(BigDecimal("12.344"), "USD"))
        assertEquals(Money(4500, "USD"), Money.of(45.0, "USD"))
        // Yen has no minor unit.
        assertEquals(Money(13, "JPY"), Money.of(12.5, "JPY"))
    }

    @Test
    fun `fraction digits follow the currency, defaulting to two`() {
        assertEquals(2, Money.fractionDigits("USD"))
        assertEquals(0, Money.fractionDigits("JPY"))
        assertEquals(3, Money.fractionDigits("KWD"))
        assertEquals(2, Money.fractionDigits("NOT-A-CURRENCY"))
    }

    @Test
    fun `decimal value uses the currency scale`() {
        assertEquals(BigDecimal("12.50"), Money(1250, "USD").decimal)
        assertEquals(BigDecimal("1250"), Money(1250, "JPY").decimal)
    }

    @Test
    fun `formats whole amounts without trailing zeros`() {
        assertEquals("$45", Money(4500, "USD").format(Locale.US))
        assertEquals("$12.50", Money(1250, "USD").format(Locale.US))
        assertEquals("$1,234.56", Money(123456, "USD").format(Locale.US))
    }

    @Test
    fun `keeps every decimal for currencies with three minor digits`() {
        // 1.500 KWD is not a whole amount; it used to be shown as "1.5".
        val formatted = Money(1500, "KWD").format(Locale.US)
        assertTrue(formatted, formatted.endsWith("1.500"))
        assertTrue(Money(2000, "KWD").format(Locale.US).endsWith("2"))
    }

    @Test
    fun `validates ISO 4217 codes`() {
        assertTrue(Money.isValidCurrency("USD"))
        assertTrue(Money.isValidCurrency("INR"))
        assertFalse(Money.isValidCurrency("usd"))
        assertFalse(Money.isValidCurrency("$"))
        assertFalse(Money.isValidCurrency("DOLLARS"))
        assertFalse(Money.isValidCurrency("QQQ"))
        assertFalse(Money.isValidCurrency(""))
    }
}
