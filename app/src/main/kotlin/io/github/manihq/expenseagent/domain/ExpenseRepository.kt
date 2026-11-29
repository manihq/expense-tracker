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
    suspend fun spent(category: Category, month: YearMonth, currency: String): Money
    suspend fun expensesBetween(from: LocalDate, to: LocalDate): List<Expense>
    suspend fun budget(category: Category): Budget?
    suspend fun setBudget(budget: Budget)
}
