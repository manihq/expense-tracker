package io.github.manihq.expenseagent.fakes

import io.github.manihq.expenseagent.domain.Budget
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.ExpenseRepository
import io.github.manihq.expenseagent.domain.Money
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import java.time.YearMonth

/** Behaves like the Room repository (including idempotent inserts), without a database. */
class InMemoryExpenseRepository : ExpenseRepository {
    val expenses = MutableStateFlow<List<Expense>>(emptyList())
    val budgets = MutableStateFlow<List<Budget>>(emptyList())
    private var nextId = 1L

    override fun observeExpenses(): Flow<List<Expense>> = expenses
    override fun observeBudgets(): Flow<List<Budget>> = budgets

    override suspend fun add(expense: Expense): Expense {
        expense.sourceId?.let { id -> expenses.value.firstOrNull { it.sourceId == id }?.let { return it } }
        val saved = expense.copy(id = nextId++)
        expenses.value = expenses.value + saved
        return saved
    }

    override suspend fun deleteLatest(): Expense? {
        val last = expenses.value.maxByOrNull { it.id } ?: return null
        expenses.value = expenses.value - last
        return last
    }

    override suspend fun expense(id: Long): Expense? = expenses.value.firstOrNull { it.id == id }

    override suspend fun update(expense: Expense): Expense? {
        val existing = expenses.value.firstOrNull { it.id == expense.id } ?: return null
        val updated = expense.copy(sourceId = existing.sourceId)
        expenses.value = expenses.value.map { if (it.id == expense.id) updated else it }
        return updated
    }

    override suspend fun delete(id: Long): Expense? {
        val existing = expenses.value.firstOrNull { it.id == id } ?: return null
        expenses.value = expenses.value - existing
        return existing
    }

    override suspend fun spent(category: Category, month: YearMonth, currency: String): Money =
        expenses.value.filter { it.category == category && YearMonth.from(it.date) == month && it.amount.currency == currency }
            .fold(Money.zero(currency)) { acc, e -> acc + e.amount }

    override suspend fun expensesBetween(from: LocalDate, to: LocalDate): List<Expense> =
        expenses.value.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }

    override suspend fun budget(category: Category): Budget? = budgets.value.firstOrNull { it.category == category }

    override suspend fun setBudget(budget: Budget) {
        budgets.value = budgets.value.filterNot { it.category == budget.category } + budget
    }
}
