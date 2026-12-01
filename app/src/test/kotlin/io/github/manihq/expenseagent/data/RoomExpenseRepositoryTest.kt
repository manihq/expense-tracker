package io.github.manihq.expenseagent.data

import io.github.manihq.expenseagent.data.db.AppDatabase
import io.github.manihq.expenseagent.data.db.BudgetDao
import io.github.manihq.expenseagent.data.db.BudgetEntity
import io.github.manihq.expenseagent.data.db.ExpenseDao
import io.github.manihq.expenseagent.data.db.ExpenseEntity
import io.github.manihq.expenseagent.data.db.RoomExpenseRepository
import io.github.manihq.expenseagent.data.db.toDomain
import io.github.manihq.expenseagent.data.db.toEntity
import io.github.manihq.expenseagent.domain.Budget
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.fakes.TestAppDispatchers
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/**
 * Covers the query and mapping code. `add` and `deleteLatest` run inside a Room transaction,
 * which needs a real database; their idempotency contract is exercised through
 * InMemoryExpenseRepository in ExpenseToolsTest.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoomExpenseRepositoryTest {

    private val expenseDao = mockk<ExpenseDao>()
    private val budgetDao = mockk<BudgetDao>()
    private val db = mockk<AppDatabase> {
        every { expenses() } returns expenseDao
        every { budgets() } returns budgetDao
    }

    private val lunchEntity = ExpenseEntity(
        id = 7,
        amountMinor = 4500,
        currency = "USD",
        category = "FOOD",
        note = "Lunch with client",
        epochDay = LocalDate.of(2026, 11, 29).toEpochDay(),
        sourceId = "turn#0",
        createdAt = 99,
    )
    private val lunch = Expense(
        id = 7,
        amount = Money(4500, "USD"),
        category = Category.FOOD,
        note = "Lunch with client",
        date = LocalDate.of(2026, 11, 29),
        sourceId = "turn#0",
    )

    private fun TestScope.repository() = RoomExpenseRepository(db, TestAppDispatchers(UnconfinedTestDispatcher(testScheduler))) { 99 }

    @Test
    fun `entities map to domain models and back`() {
        assertEquals(lunch, lunchEntity.toDomain())
        // New rows always get id 0 so Room assigns one.
        assertEquals(lunchEntity.copy(id = 0, createdAt = 123), lunch.toEntity(createdAt = 123))
        assertEquals(Budget(Category.TRAVEL, Money(50000, "EUR")), BudgetEntity("TRAVEL", 50000, "EUR").toDomain())
    }

    @Test
    fun `unknown stored categories become OTHER`() {
        assertEquals(Category.OTHER, lunchEntity.copy(category = "REMOVED_CATEGORY").toDomain().category)
        assertEquals(Category.OTHER, BudgetEntity("REMOVED_CATEGORY", 1, "USD").toDomain().category)
    }

    @Test
    fun `observes expenses and budgets as domain models`() = runTest {
        every { expenseDao.observeAll() } returns flowOf(listOf(lunchEntity))
        every { budgetDao.observeAll() } returns flowOf(listOf(BudgetEntity("FOOD", 30000, "USD")))
        val repository = repository()

        assertEquals(listOf(lunch), repository.observeExpenses().first())
        assertEquals(listOf(Budget(Category.FOOD, Money(30000, "USD"))), repository.observeBudgets().first())
    }

    @Test
    fun `spent sums the whole calendar month`() = runTest {
        val from = LocalDate.of(2026, 11, 1).toEpochDay()
        val to = LocalDate.of(2026, 11, 30).toEpochDay()
        coEvery { expenseDao.sum("FOOD", "USD", from, to) } returns 12345

        assertEquals(Money(12345, "USD"), repository().spent(Category.FOOD, YearMonth.of(2026, 11), "USD"))
    }

    @Test
    fun `expensesBetween queries inclusive epoch days`() = runTest {
        val from = LocalDate.of(2026, 11, 23)
        val to = LocalDate.of(2026, 11, 29)
        coEvery { expenseDao.between(from.toEpochDay(), to.toEpochDay()) } returns listOf(lunchEntity)

        assertEquals(listOf(lunch), repository().expensesBetween(from, to))
    }

    @Test
    fun `reads and writes budgets by category name`() = runTest {
        coEvery { budgetDao.find("FOOD") } returns BudgetEntity("FOOD", 30000, "USD")
        coEvery { budgetDao.find("TRAVEL") } returns null
        coEvery { budgetDao.upsert(any()) } just runs
        val repository = repository()

        assertEquals(Budget(Category.FOOD, Money(30000, "USD")), repository.budget(Category.FOOD))
        assertNull(repository.budget(Category.TRAVEL))

        repository.setBudget(Budget(Category.HEALTH, Money(2000, "INR")))
        coVerify { budgetDao.upsert(BudgetEntity("HEALTH", 2000, "INR")) }
    }
}
