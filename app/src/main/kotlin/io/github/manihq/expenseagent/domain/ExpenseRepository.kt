package io.github.manihq.expenseagent.domain

import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.YearMonth

interface ExpenseRepository {
    fun observeExpenses(): Flow<List<Expense>>
    fun observeBudgets(): Flow<List<Budget>>

    /** Inserts [expense]. If one with the same non-null `sourceId` exists, returns it instead. */
    suspend fun add(expense: Expense): Expense
    suspend fun deleteLatest(): Expense?

    suspend fun expense(id: Long): Expense?

    /**
     * Replaces the amount, category, note and date of the expense with `expense.id`, keeping its
     * `sourceId`. Returns the stored expense, or null if no expense has that id.
     */
    suspend fun update(expense: Expense): Expense?

    /** Deletes the expense with [id] and returns it, or null if there was none. */
    suspend fun delete(id: Long): Expense?
    suspend fun spent(category: Category, month: YearMonth, currency: String): Money
    suspend fun expensesBetween(from: LocalDate, to: LocalDate): List<Expense>
    suspend fun budget(category: Category): Budget?
    suspend fun setBudget(budget: Budget)
}
