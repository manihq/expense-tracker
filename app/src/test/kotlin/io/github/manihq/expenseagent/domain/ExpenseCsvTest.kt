package io.github.manihq.expenseagent.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ExpenseCsvTest {

    @Test
    fun `quotes special characters and neutralises formulas`() {
        val day = LocalDate.of(2026, 11, 29)
        val csv = ExpenseCsv.write(
            listOf(
                Expense(2, Money(1500, "KWD"), Category.WORK, "=HYPERLINK(\"x\")", day),
                Expense(1, Money(800, "JPY"), Category.FOOD, "Ramen \"tonkotsu\"\nlate", day),
            ),
        )
        val lines = csv.split("\r\n")
        assertEquals("date,amount,currency,category,note", lines[0])
        // Sorted by date, then id; JPY has no decimals, KWD has three.
        assertEquals("2026-11-29,800,JPY,Food & dining,\"Ramen \"\"tonkotsu\"\"\nlate\"", lines[1])
        assertEquals("2026-11-29,1.500,KWD,Work,\"'=HYPERLINK(\"\"x\"\")\"", lines[2])
        assertEquals("", lines[3])
    }
}
