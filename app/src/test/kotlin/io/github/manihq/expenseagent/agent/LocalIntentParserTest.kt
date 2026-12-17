package io.github.manihq.expenseagent.agent

import io.github.manihq.expenseagent.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LocalIntentParserTest {

    private val today = LocalDate.of(2026, 11, 29)
    private val parser = LocalIntentParser { today }

    private fun tool(input: String): Pair<String, Map<String, Any?>> {
        val intent = parser.parse(input)
        assertTrue("expected a tool for '$input' but got $intent", intent is LocalIntentParser.Intent.Tool)
        intent as LocalIntentParser.Intent.Tool
        @Suppress("UNCHECKED_CAST")
        return intent.name to (Json.parse(intent.argumentsJson) as Map<String, Any?>)
    }

    @Test
    fun `logs the resume example`() {
        val (name, args) = tool("Log \$45 lunch with client")
        assertEquals(ExpenseTools.LOG_EXPENSE, name)
        assertEquals(45.0, args["amount"])
        assertEquals("FOOD", args["category"])
        assertEquals("Lunch with client", args["note"])
        assertEquals("USD", args["currency"])
    }

    @Test
    fun `understands relative dates and transport`() {
        val (_, args) = tool("spent 12.50 on uber yesterday")
        assertEquals(12.5, args["amount"])
        assertEquals("TRANSPORT", args["category"])
        assertEquals("Uber", args["note"])
        assertEquals("2026-11-28", args["date"])

        assertEquals("2026-11-26", tool("movie 300 3 days ago").second["date"])
    }

    @Test
    fun `reads currency symbols and thousands separators`() {
        val (_, rupees) = tool("₹1,250 groceries")
        assertEquals(1250.0, rupees["amount"])
        assertEquals("INR", rupees["currency"])
        assertEquals("EUR", tool("€8 coffee").second["currency"])
    }

    @Test
    fun `a decimal comma is read as a decimal separator`() {
        val (_, lunch) = tool("spent 12,50 on lunch")
        assertEquals(12.5, lunch["amount"])
        assertEquals("Lunch", lunch["note"])
        assertEquals(1250.0, tool("1,250 groceries").second["amount"])
        assertEquals(1250.75, tool("€1.250,75 rent").second["amount"])
        assertEquals(1250.75, tool("1,250.75 tv").second["amount"])
        assertEquals(3.5, tool("3,5 tea").second["amount"])
    }

    @Test
    fun `unknown spending falls back to OTHER`() {
        assertEquals("OTHER", tool("paid 30 for a haircut").second["category"])
    }

    @Test
    fun `budgets, summaries and undo`() {
        val (budget, budgetArgs) = tool("Set my food budget to \$300")
        assertEquals(ExpenseTools.SET_BUDGET, budget)
        assertEquals(mapOf("category" to "FOOD", "amount" to 300.0), budgetArgs)

        val (summary, summaryArgs) = tool("How much did I spend on transport this week?")
        assertEquals(ExpenseTools.SPENDING_SUMMARY, summary)
        assertEquals("WEEK", summaryArgs["period"])
        assertEquals("TRANSPORT", summaryArgs["category"])

        assertEquals(ExpenseTools.UNDO_LAST, tool("undo").first)
        assertEquals(ExpenseTools.UNDO_LAST, tool("delete last expense").first)
    }

    @Test
    fun `small talk is not mistaken for an expense`() {
        assertEquals(LocalIntentParser.Intent.Unknown, parser.parse("hello there"))
        assertEquals(LocalIntentParser.Intent.Unknown, parser.parse(""))
        assertEquals(LocalIntentParser.Intent.Unknown, parser.parse("set a budget"))
    }

    @Test
    fun `recognises yen written as a code`() {
        assertEquals("JPY", tool("500 jpy ramen").second["currency"])
        assertEquals("JPY", tool("jpy 1200 taxi").second["currency"])
        assertEquals("JPY", tool("¥800 lunch").second["currency"])
    }

    @Test
    fun `remove and delete target one expense`() {
        val (name, args) = tool("remove yesterday's uber")
        assertEquals(ExpenseTools.DELETE_EXPENSE, name)
        assertEquals("uber", args["match"])
        assertEquals("2026-11-28", args["on_date"])

        assertEquals(mapOf<String, Any?>("id" to 12L), tool("delete #12").second)
        assertEquals(mapOf<String, Any?>("id" to 7L), tool("delete expense 7").second)
        assertEquals(mapOf<String, Any?>("match" to "the coffee"), tool("delete the coffee").second)
        // "delete last" is still undo.
        assertEquals(ExpenseTools.UNDO_LAST, tool("delete last").first)
        assertTrue(parser.parse("delete") is LocalIntentParser.Intent.Unknown)
    }

    @Test
    fun `change an amount or a category`() {
        val (name, args) = tool("change the coffee to \$5")
        assertEquals(ExpenseTools.EDIT_EXPENSE, name)
        assertEquals("the coffee", args["match"])
        assertEquals(5.0, args["amount"])
        assertEquals("USD", args["currency"])

        val (_, category) = tool("change yesterday's uber to travel")
        assertEquals("uber", category["match"])
        assertEquals("2026-11-28", category["on_date"])
        assertEquals("TRAVEL", category["category"])

        // Budgets keep their own phrasing.
        assertEquals(ExpenseTools.SET_BUDGET, tool("change my food budget to \$300").first)
    }
}
