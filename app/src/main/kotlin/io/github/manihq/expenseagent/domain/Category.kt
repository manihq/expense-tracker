package io.github.manihq.expenseagent.domain

/** Spending categories the agent can assign. `keywords` drive the offline parser. */
enum class Category(val label: String, val emoji: String, val keywords: List<String>) {
    FOOD("Food & dining", "🍜", listOf("lunch", "dinner", "breakfast", "coffee", "food", "restaurant", "snack", "groceries", "grocery", "pizza", "tea", "brunch", "meal")),
    TRANSPORT("Transport", "🚕", listOf("uber", "taxi", "cab", "bus", "train", "metro", "fuel", "petrol", "gas", "parking", "toll", "ola", "lyft")),
    SHOPPING("Shopping", "🛍️", listOf("shoes", "clothes", "shirt", "amazon", "shopping", "gift", "headphones", "book", "books")),
    BILLS("Bills & utilities", "💡", listOf("rent", "electricity", "internet", "wifi", "phone bill", "water bill", "utility", "insurance", "subscription")),
    ENTERTAINMENT("Entertainment", "🎬", listOf("movie", "movies", "netflix", "spotify", "concert", "game", "games", "cinema", "show")),
    HEALTH("Health", "💊", listOf("pharmacy", "medicine", "doctor", "gym", "dentist", "hospital", "clinic")),
    TRAVEL("Travel", "✈️", listOf("flight", "hotel", "airbnb", "trip", "visa", "luggage")),
    WORK("Work", "💼", listOf("client", "office", "software", "coworking", "conference")),
    OTHER("Other", "🧾", emptyList());

    companion object {
        /** Accepts enum names and labels, case-insensitive; unknown values fall back to [OTHER]. */
        fun from(value: String?): Category {
            if (value.isNullOrBlank()) return OTHER
            val v = value.trim()
            return entries.firstOrNull { it.name.equals(v, true) || it.label.equals(v, true) }
                ?: entries.firstOrNull { c -> c.label.split(" ", "&").any { it.isNotBlank() && it.equals(v, true) } }
                ?: OTHER
        }
    }
}
