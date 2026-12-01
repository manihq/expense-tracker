package io.github.manihq.expenseagent.data.db

import androidx.room.withTransaction
import io.github.manihq.expenseagent.domain.Budget
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.ExpenseRepository
import io.github.manihq.expenseagent.domain.Money
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.YearMonth

class RoomExpenseRepository(
    private val db: AppDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) : ExpenseRepository {

    private val expenses = db.expenses()
    private val budgets = db.budgets()

    override fun observeExpenses(): Flow<List<Expense>> = expenses.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeBudgets(): Flow<List<Budget>> = budgets.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun add(expense: Expense): Expense = db.withTransaction {
        expense.sourceId?.let { source -> expenses.findBySource(source)?.let { return@withTransaction it.toDomain() } }
        val id = expenses.insert(expense.toEntity(now()))
        if (id == -1L) expenses.findBySource(expense.sourceId!!)!!.toDomain() else expense.copy(id = id)
    }

    override suspend fun deleteLatest(): Expense? = db.withTransaction {
        val latest = expenses.latest() ?: return@withTransaction null
        expenses.delete(latest.id)
        latest.toDomain()
    }

    override suspend fun spent(category: Category, month: YearMonth, currency: String): Money {
        val minor = expenses.sum(category.name, currency, month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay())
        return Money(minor, currency)
    }

    override suspend fun expensesBetween(from: LocalDate, to: LocalDate): List<Expense> =
        expenses.between(from.toEpochDay(), to.toEpochDay()).map { it.toDomain() }

    override suspend fun budget(category: Category): Budget? = budgets.find(category.name)?.toDomain()

    override suspend fun setBudget(budget: Budget) {
        budgets.upsert(BudgetEntity(budget.category.name, budget.monthlyLimit.minor, budget.monthlyLimit.currency))
    }
}

internal fun ExpenseEntity.toDomain() = Expense(
    id = id,
    amount = Money(amountMinor, currency),
    category = Category.from(category),
    note = note,
    date = LocalDate.ofEpochDay(epochDay),
    sourceId = sourceId,
)

internal fun Expense.toEntity(createdAt: Long) = ExpenseEntity(
    id = 0,
    amountMinor = amount.minor,
    currency = amount.currency,
    category = category.name,
    note = note,
    epochDay = date.toEpochDay(),
    sourceId = sourceId,
    createdAt = createdAt,
)

internal fun BudgetEntity.toDomain() = Budget(Category.from(category), Money(limitMinor, currency))
