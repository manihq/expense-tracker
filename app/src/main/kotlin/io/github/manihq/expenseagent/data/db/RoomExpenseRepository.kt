package io.github.manihq.expenseagent.data.db

import androidx.room.withTransaction
import io.github.manihq.expenseagent.core.AppDispatchers
import io.github.manihq.expenseagent.core.DefaultAppDispatchers
import io.github.manihq.expenseagent.domain.Budget
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.ExpenseRepository
import io.github.manihq.expenseagent.domain.Money
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

/**
 * Room-backed repository. Every query and the entity → domain mapping run on [AppDispatchers.io],
 * so callers on the main thread never touch the database or allocate the mapped lists.
 */
class RoomExpenseRepository(
    private val db: AppDatabase,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
    private val now: () -> Long = System::currentTimeMillis,
) : ExpenseRepository {

    private val expenses = db.expenses()
    private val budgets = db.budgets()

    // Room re-emits on every write to the table; distinctUntilChanged drops identical results
    // so downstream aggregation (and recomposition) only happens when the data really changed.
    override fun observeExpenses(): Flow<List<Expense>> = expenses.observeAll()
        .distinctUntilChanged()
        .map { list -> list.map { it.toDomain() } }
        .flowOn(dispatchers.io)

    override fun observeBudgets(): Flow<List<Budget>> = budgets.observeAll()
        .distinctUntilChanged()
        .map { list -> list.map { it.toDomain() } }
        .flowOn(dispatchers.io)

    override suspend fun add(expense: Expense): Expense = withContext(dispatchers.io) {
        db.withTransaction {
            expense.sourceId?.let { source -> expenses.findBySource(source)?.let { return@withTransaction it.toDomain() } }
            val id = expenses.insert(expense.toEntity(now()))
            if (id == -1L) expenses.findBySource(expense.sourceId!!)!!.toDomain() else expense.copy(id = id)
        }
    }

    override suspend fun deleteLatest(): Expense? = withContext(dispatchers.io) {
        db.withTransaction {
            val latest = expenses.latest() ?: return@withTransaction null
            expenses.delete(latest.id)
            latest.toDomain()
        }
    }

    override suspend fun expense(id: Long): Expense? = withContext(dispatchers.io) {
        expenses.findById(id)?.toDomain()
    }

    override suspend fun update(expense: Expense): Expense? = withContext(dispatchers.io) {
        db.withTransaction {
            val changed = expenses.update(
                id = expense.id,
                amountMinor = expense.amount.minor,
                currency = expense.amount.currency,
                category = expense.category.name,
                note = expense.note,
                epochDay = expense.date.toEpochDay(),
            )
            if (changed == 0) null else expenses.findById(expense.id)?.toDomain()
        }
    }

    override suspend fun delete(id: Long): Expense? = withContext(dispatchers.io) {
        db.withTransaction {
            val existing = expenses.findById(id) ?: return@withTransaction null
            expenses.delete(id)
            existing.toDomain()
        }
    }

    override suspend fun spent(category: Category, month: YearMonth, currency: String): Money = withContext(dispatchers.io) {
        val minor = expenses.sum(category.name, currency, month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay())
        Money(minor, currency)
    }

    override suspend fun expensesBetween(from: LocalDate, to: LocalDate): List<Expense> = withContext(dispatchers.io) {
        expenses.between(from.toEpochDay(), to.toEpochDay()).map { it.toDomain() }
    }

    override suspend fun budget(category: Category): Budget? = withContext(dispatchers.io) {
        budgets.find(category.name)?.toDomain()
    }

    override suspend fun setBudget(budget: Budget) = withContext(dispatchers.io) {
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
