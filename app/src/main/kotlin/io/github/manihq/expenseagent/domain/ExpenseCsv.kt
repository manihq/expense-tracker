package io.github.manihq.expenseagent.domain

/**
 * Writes expenses as RFC 4180 CSV for spreadsheets.
 *
 * Amounts are plain decimals with a dot ("45.50"), not locale-formatted, so every spreadsheet
 * reads them as numbers; the currency is its own column. Notes that start with `=`, `+`, `-`,
 * `@`, tab or carriage return get a leading apostrophe, so a spreadsheet never runs them as a
 * formula (CSV injection).
 */
object ExpenseCsv {
    val HEADER = listOf("date", "amount", "currency", "category", "note")

    fun write(expenses: List<Expense>): String {
        val sb = StringBuilder()
        row(sb, HEADER)
        expenses.sortedWith(compareBy<Expense> { it.date }.thenBy { it.id }).forEach { e ->
            row(
                sb,
                listOf(
                    e.date.toString(),
                    e.amount.decimal.toPlainString(),
                    e.amount.currency,
                    e.category.label,
                    neutralise(e.note),
                ),
            )
        }
        return sb.toString()
    }

    private fun row(sb: StringBuilder, cells: List<String>) {
        cells.forEachIndexed { i, cell ->
            if (i > 0) sb.append(',')
            sb.append(escape(cell))
        }
        sb.append("\r\n")
    }

    private fun escape(cell: String): String =
        if (cell.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + cell.replace("\"", "\"\"") + "\"" else cell

    private fun neutralise(text: String): String =
        if (text.isNotEmpty() && text[0] in FORMULA_START) "'$text" else text

    private val FORMULA_START = charArrayOf('=', '+', '-', '@', '\t', '\r')
}
