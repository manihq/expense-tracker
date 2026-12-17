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
 *  "undo"                               -> undo_last_expense()
 *  "remove yesterday's uber"            -> delete_expense(match = "uber", on_date = yesterday)
 *  "delete #12"                         -> delete_expense(id = 12)
 *  "change the coffee to $5"            -> edit_expense(match = "coffee", amount = 5)
 *  "change yesterday's uber to travel"  -> edit_expense(match = "uber", on_date = yesterday, category = TRAVEL)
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

        EDIT.find(lower)?.let { m ->
            val args = lookup(m.groupValues[2]) ?: return Intent.Unknown
            val value = m.groupValues[3]
            val amount = findAmount(value)
            if (amount != null) {
                args["amount"] = amount.value
                amount.currency?.let { args["currency"] = it }
            } else {
                args["category"] = (categoryIn(value) ?: return Intent.Unknown).name
            }
            return tool(ExpenseTools.EDIT_EXPENSE, args)
        }

        DELETE.find(lower)?.let { m ->
            val args = lookup(m.groupValues[2]) ?: return Intent.Unknown
            return tool(ExpenseTools.DELETE_EXPENSE, args)
        }

        if (SUMMARY.containsMatchIn(lower)) {
            val period = when {
                "today" in lower -> Period.TODAY
                "week" in lower -> Period.WEEK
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

    /** Lookup arguments for edit/delete: an id ("#12", "expense 12") or match words plus an optional day. */
    private fun lookup(target: String): MutableMap<String, Any?>? {
        ID.find(target)?.let { m ->
            val id = (m.groups[1] ?: m.groups[2])!!.value.toLong()
            return mutableMapOf("id" to id)
        }
        val hasDate = RELATIVE_DAY.containsMatchIn(target)
        var match = DATE_WORDS.replace(target, " ")
        findAmount(match)?.let { match = match.replace(it.matched, " ") }
        match = match.replace("'s", " ").replace(Regex("\\s+"), " ").trim().trim('.', ',', '!', '?')
        if (match.isBlank() && !hasDate) return null
        val args = mutableMapOf<String, Any?>()
        if (match.isNotBlank()) args["match"] = match
        if (hasDate) args["on_date"] = dateIn(target).toString()
        return args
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
        val DELETE = Regex("^(delete|remove)\\b\\s*(.*)$")
        val EDIT = Regex("^(change|edit|update|fix|correct)\\s+(.+?)\\s+to\\s+(.+)$")
        val ID = Regex("(?:^|\\s)#(\\d+)\\b|\\b(?:id|expense|entry|number)\\s*#?(\\d+)\\b")
        val RELATIVE_DAY = Regex("\\b(today|yesterday|\\d+ days? ago)\\b")
        val SUMMARY = Regex("how much|total|summary|spent (this|today|so far)|spending")
        val DAYS_AGO = Regex("(\\d+) days? ago")
        val LEADING_VERB = Regex("^\\s*(log|add|record|spent|paid|i spent|i paid|track)\\b\\s*", RegexOption.IGNORE_CASE)
        val DATE_WORDS = Regex("\\b(today|yesterday|\\d+ days? ago|dollars?|bucks)\\b", RegexOption.IGNORE_CASE)
    }
}
