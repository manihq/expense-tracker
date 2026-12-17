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

    @Test
    fun `yesterday covers the previous day`() {
        val wednesday = LocalDate.of(2026, 12, 2)
        assertEquals(wednesday..wednesday, Period.YESTERDAY.range(thursday))
        // Crosses a month boundary.
        assertEquals(LocalDate.of(2026, 11, 30)..LocalDate.of(2026, 11, 30), Period.YESTERDAY.range(LocalDate.of(2026, 12, 1)))
    }

    @Test
    fun `last week is the previous full Monday to Sunday`() {
        assertEquals(LocalDate.of(2026, 11, 23)..LocalDate.of(2026, 11, 29), Period.LAST_WEEK.range(thursday))
        val monday = LocalDate.of(2026, 11, 30)
        assertEquals(LocalDate.of(2026, 11, 23)..LocalDate.of(2026, 11, 29), Period.LAST_WEEK.range(monday))
    }

    @Test
    fun `last month is the whole previous calendar month`() {
        assertEquals(LocalDate.of(2026, 11, 1)..LocalDate.of(2026, 11, 30), Period.LAST_MONTH.range(thursday))
        // January looks back into the previous year, and leap-year February has 29 days.
        assertEquals(LocalDate.of(2025, 12, 1)..LocalDate.of(2025, 12, 31), Period.LAST_MONTH.range(LocalDate.of(2026, 1, 15)))
        assertEquals(LocalDate.of(2028, 2, 1)..LocalDate.of(2028, 2, 29), Period.LAST_MONTH.range(LocalDate.of(2028, 3, 31)))
    }

    @Test
    fun `parses past period names and labels`() {
        assertEquals(Period.LAST_MONTH, Period.from("LAST_MONTH"))
        assertEquals(Period.LAST_MONTH, Period.from("last month"))
        assertEquals(Period.LAST_WEEK, Period.from("last week"))
        assertEquals(Period.YESTERDAY, Period.from("yesterday"))
    }
}
