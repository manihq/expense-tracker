package io.github.manihq.expenseagent.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class PeriodTest {

    private val thursday = LocalDate.of(2026, 12, 3)

    @Test
    fun `today covers a single day`() {
        assertEquals(thursday..thursday, Period.TODAY.range(thursday))
    }

    @Test
    fun `week starts on Monday`() {
        assertEquals(LocalDate.of(2026, 11, 30)..thursday, Period.WEEK.range(thursday))
        val monday = LocalDate.of(2026, 11, 30)
        assertEquals(monday..monday, Period.WEEK.range(monday))
    }

    @Test
    fun `month starts on the first`() {
        assertEquals(LocalDate.of(2026, 12, 1)..thursday, Period.MONTH.range(thursday))
    }

    @Test
    fun `parses names and labels, defaulting to MONTH`() {
        assertEquals(Period.WEEK, Period.from("week"))
        assertEquals(Period.WEEK, Period.from("this week"))
        assertEquals(Period.TODAY, Period.from("TODAY"))
        assertEquals(Period.MONTH, Period.from(null))
        assertEquals(Period.MONTH, Period.from("fortnight"))
    }
}
