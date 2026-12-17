package io.github.manihq.expenseagent.agent

import io.github.manihq.expenseagent.core.Json
import io.github.manihq.expenseagent.domain.AmountParser
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Period
import io.github.manihq.performanceguard.PerformanceGuard
import java.time.LocalDate

/**
 * Understands the common requests without a network call, so the app works offline and
 * without an API key. The LLM path handles everything else.
 *
 *  "Log $45 lunch with client"          -> log_expense(45, FOOD, "Lunch with client")
 *  "spent 12.50 on uber yesterday"      -> log_expense(12.5, TRANSPORT, "Uber", yesterday)
 *  "12,50 coffee"                       -> log_expense(12.5, FOOD, "Coffee")   (decimal comma)
 *  "set my food budget to $300"         -> set_budget(FOOD, 300)
 *  "how much did I spend this week?"    -> get_spending_summary(WEEK)
 *  "what did I spend last month?"       -> get_spending_summary(LAST_MONTH)
 *  "undo"                               -> undo_last_expense()
 */
class LocalIntentParser(private val today: () -> LocalDate) {

    sealed interface Intent {
        data class Tool(val name: String, val argumentsJson: String) : Intent
        data object Unknown : Intent
    }

    @PerformanceGuard
    fun parse(input: String): Intent {
        val text = input.trim()
        val lower = text.lowercase()
        if (lower.isEmpty()) return Intent.Unknown

        if (UNDO.containsMatchIn(lower)) return tool(ExpenseTools.UNDO_LAST, emptyMap())

        if ("budget" in lower) {
            val amount = findAmount(lower) ?: return Intent.Unknown
            val category = categoryIn(lower) ?: return Intent.Unknown
            return tool(ExpenseTools.SET_BUDGET, mapOf("category" to category.name, "amount" to amount.value))
        }

        if (SUMMARY.containsMatchIn(lower)) {
            val period = when {
                "yesterday" in lower -> Period.YESTERDAY
                "today" in lower -> Period.TODAY
                LAST_WEEK.containsMatchIn(lower) -> Period.LAST_WEEK
                "week" in lower -> Period.WEEK
                LAST_MONTH.containsMatchIn(lower) -> Period.LAST_MONTH
                else -> Period.MONTH
            }
            val args = mutableMapOf<String, Any?>("period" to period.name)
            categoryIn(lower)?.let { args["category"] = it.name }
            return tool(ExpenseTools.SPENDING_SUMMARY, args)
        }

        val amount = findAmount(lower) ?: return Intent.Unknown
        val date = dateIn(lower)
        val note = noteFrom(text, amount.matched)
        val category = categoryIn(lower) ?: Category.OTHER
        val args = mutableMapOf<String, Any?>(
            "amount" to amount.value,
            "category" to category.name,
            "note" to note.ifBlank { category.label },
        )
        amount.currency?.let { args["currency"] = it }
        if (date != today()) args["date"] = date.toString()
        return tool(ExpenseTools.LOG_EXPENSE, args)
    }

    private data class Amount(val value: Double, val currency: String?, val matched: String)

    private fun findAmount(lower: String): Amount? {
        val m = AMOUNT.find(lower) ?: return null
        val symbol = m.groups["pre"]?.value ?: m.groups["post"]?.value
        val value = AmountParser.parse(m.groups["num"]!!.value)?.toDouble() ?: return null
        return Amount(value, symbol?.let { CURRENCIES[it.trim()] }, m.value)
    }

    private fun categoryIn(lower: String): Category? {
        val words = lower.split(Regex("[^a-z]+")).toSet()
        Category.entries.firstOrNull { it.name.lowercase() in words }?.let { return it }
        return Category.entries.firstOrNull { c -> c.keywords.any { k -> if (' ' in k) k in lower else k in words } }
    }

    private fun dateIn(lower: String): LocalDate {
        val now = today()
        DAYS_AGO.find(lower)?.let { return now.minusDays(it.groupValues[1].toLong()) }
        return if ("yesterday" in lower) now.minusDays(1) else now
    }

    private fun noteFrom(original: String, amountText: String): String {
        var note = original.replace(Regex(Regex.escape(amountText), RegexOption.IGNORE_CASE), " ")
        note = LEADING_VERB.replace(note, "")
        note = DATE_WORDS.replace(note, " ")
        note = Regex("^\\s*(on|for|at)\\s+", RegexOption.IGNORE_CASE).replace(note.trim(), "")
        return note.replace(Regex("\\s+"), " ").trim().trim('.', ',', '!').replaceFirstChar { it.uppercase() }
    }

    private fun tool(name: String, args: Map<String, Any?>) = Intent.Tool(name, Json.write(args, indent = false))

    private companion object {
        val CURRENCIES = mapOf(
            "$" to "USD", "usd" to "USD", "€" to "EUR", "eur" to "EUR", "£" to "GBP", "gbp" to "GBP",
            "₹" to "INR", "rs" to "INR", "rs." to "INR", "inr" to "INR", "¥" to "JPY", "jpy" to "JPY",
        )
        val AMOUNT = Regex(
            "(?<pre>[$€£₹¥]|\\b(?:rs\\.?|usd|eur|gbp|inr|jpy)\\s?)?(?<num>\\d{1,3}(?:\\.\\d{3})+,\\d{1,2}|\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+,\\d{1,2}|\\d+(?:\\.\\d{1,2})?)(?:\\s?(?<post>usd|eur|gbp|inr|jpy|rs|dollars?|bucks))?\\b",
        )
        val UNDO = Regex("^(undo|delete (the )?last|remove (the )?last)")
        val SUMMARY = Regex("how much|total|summary|spent (this|today|so far)|spend (this|today|yesterday|last|so far)|did i spend|spending")
        val LAST_WEEK = Regex("\\b(last|previous|past) week\\b")
        val LAST_MONTH = Regex("\\b(last|previous|past) month\\b")
        val DAYS_AGO = Regex("(\\d+) days? ago")
        val LEADING_VERB = Regex("^\\s*(log|add|record|spent|paid|i spent|i paid|track)\\b\\s*", RegexOption.IGNORE_CASE)
        val DATE_WORDS = Regex("\\b(today|yesterday|\\d+ days? ago|dollars?|bucks)\\b", RegexOption.IGNORE_CASE)
    }
}
