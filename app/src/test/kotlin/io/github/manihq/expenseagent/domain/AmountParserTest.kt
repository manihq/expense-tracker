package io.github.manihq.expenseagent.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class AmountParserTest {

    private fun parsed(text: String) = AmountParser.parse(text)?.let { BigDecimal(it.toPlainString()) }

    @Test
    fun `comma followed by one or two digits is a decimal separator`() {
        assertEquals(BigDecimal("12.50"), parsed("12,50"))
        assertEquals(BigDecimal("3.5"), parsed("3,5"))
        assertEquals(BigDecimal("1250.75"), parsed("1.250,75"))
    }

    @Test
    fun `comma before three digits or before a dot groups thousands`() {
        assertEquals(BigDecimal("1250"), parsed("1,250"))
        assertEquals(BigDecimal("1250000"), parsed("1,250,000"))
        assertEquals(BigDecimal("12500.75"), parsed("12,500.75"))
        assertEquals(BigDecimal("1250.75"), parsed("1,250.75"))
    }

    @Test
    fun `plain numbers pass through and junk is rejected`() {
        assertEquals(BigDecimal("45.5"), parsed(" 45.5 "))
        assertNull(AmountParser.parse("NaN"))
        assertNull(AmountParser.parse("-5"))
        assertNull(AmountParser.parse(""))
    }
}
