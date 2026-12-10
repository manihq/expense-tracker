package io.github.manihq.expenseagent.domain

import java.math.BigDecimal

/**
 * Reads a typed amount such as "1,250.75", "1.250,75" or "12,50" into a plain decimal.
 *
 * A comma is the decimal separator when it is the last separator and is followed by only one
 * or two digits ("12,50", "3,5", "1.250,75"); otherwise it groups thousands ("1,250",
 * "12,500.75"). Stripping every comma read "12,50" as 1250.
 */
object AmountParser {

    fun parse(text: String): BigDecimal? {
        val raw = text.trim().replace(" ", "").replace(" ", "")
        if (raw.isEmpty()) return null
        val lastComma = raw.lastIndexOf(',')
        val lastDot = raw.lastIndexOf('.')
        val normalized = when {
            lastComma < 0 -> raw
            lastDot > lastComma -> raw.replace(",", "")
            lastDot >= 0 -> raw.replace(".", "").replace(',', '.')
            DECIMAL_COMMA.matches(raw) -> raw.replace(',', '.')
            else -> raw.replace(",", "")
        }
        if (!PLAIN.matches(normalized)) return null
        return normalized.toBigDecimalOrNull()
    }

    private val DECIMAL_COMMA = Regex("\\d+,\\d{1,2}")
    private val PLAIN = Regex("\\d+(\\.\\d+)?")
}
