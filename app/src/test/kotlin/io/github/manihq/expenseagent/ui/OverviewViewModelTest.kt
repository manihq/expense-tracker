package io.github.manihq.expenseagent.ui

import io.github.manihq.expenseagent.domain.Budget
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.ExpenseRepository
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.fakes.InMemoryExpenseRepository
import io.github.manihq.expenseagent.fakes.TestAppDispatchers
import io.github.manihq.expenseagent.ui.components.BudgetLevel
import io.github.manihq.expenseagent.ui.overview.OverviewViewModel
import kotlinx.coroutines.Dispatchers
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class OverviewViewModelTest {

    private val today = LocalDate.of(2026, 11, 29)

    private val dispatcher = UnconfinedTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun usd(dollars: Long) = Money(dollars * 100, "USD")

    @Test
    fun `a budget in another currency stays visible and is marked as not comparable`() {
        val vm = OverviewViewModel(InMemoryExpenseRepository(), flowOf("INR"), TestAppDispatchers(dispatcher)) { today }
        val state = vm.build(emptyList(), listOf(Budget(Category.FOOD, usd(100))), "INR")

        val row = state.categories.single()
        assertEquals(Category.FOOD, row.category)
        assertTrue(row.status is BudgetStatus.CurrencyMismatch)
        assertEquals(BudgetLevel.NONE, row.level)
        assertTrue(row.limitText!!.contains("different currency"))
    }

    @Test
    fun `totals, budget rows and recent list`() {
        val vm = OverviewViewModel(InMemoryExpenseRepository(), flowOf("USD"), TestAppDispatchers(dispatcher)) { today }
        val expenses = listOf(
            Expense(1, usd(45), Category.FOOD, "Lunch", today),
            Expense(2, usd(40), Category.FOOD, "Dinner", today.minusDays(1)),
            Expense(3, usd(12), Category.TRANSPORT, "Uber", today),
            Expense(4, usd(300), Category.TRAVEL, "Flight", LocalDate.of(2026, 10, 3)),
            Expense(5, Money(25000, "INR"), Category.FOOD, "Thali", today),
        )

        val state = vm.build(expenses, listOf(Budget(Category.FOOD, usd(100)), Budget(Category.HEALTH, usd(50))), "USD")

        assertEquals(usd(97), state.monthTotal)
        assertEquals(usd(57), state.todayTotal)
        assertEquals(3, state.monthCount)
        // Budgeted categories first, then by amount; HEALTH has a budget but no spending yet.
        assertEquals(listOf(Category.FOOD, Category.HEALTH, Category.TRANSPORT), state.categories.map { it.category })
        assertTrue(state.categories.first().status is BudgetStatus.NearLimit)
        assertEquals(BudgetLevel.NEAR, state.categories.first().level)
        assertEquals(0.85f, state.categories.first().fraction, 0.001f)
        assertEquals(BudgetLevel.NONE, state.categories.last().level)
        assertEquals(null, state.categories.last().limitText)
        // Newest first: today's entries (latest id first), then yesterday, then last month.
        assertEquals(listOf(5L, 3L, 1L, 2L, 4L), state.recent.map { it.id })
    }

    @Test
    fun `state is published from the repository flows`() = runTest(dispatcher) {
        val repository = InMemoryExpenseRepository()
        val vm = OverviewViewModel(repository, flowOf("USD"), TestAppDispatchers(dispatcher)) { today }
        backgroundScope.launch { vm.state.collect {} }

        assertEquals(0, vm.state.value.monthCount)
        repository.add(Expense(amount = usd(12), category = Category.TRANSPORT, note = "Uber", date = today))

        val state = vm.state.value
        assertEquals(false, state.loading)
        assertEquals(1, state.monthCount)
        assertEquals(listOf("Uber"), state.recent.map { it.title })
        assertTrue(state.recent.single().subtitle.endsWith("Today"))
    }

    @Test
    fun `shows loading until the first data arrives`() = runTest(dispatcher) {
        val expenses = MutableSharedFlow<List<Expense>>()
        val repository = mockk<ExpenseRepository> {
            every { observeExpenses() } returns expenses
            every { observeBudgets() } returns flowOf(emptyList())
        }
        val vm = OverviewViewModel(repository, flowOf("USD"), TestAppDispatchers(dispatcher)) { today }
        backgroundScope.launch { vm.state.collect {} }

        assertTrue(vm.state.value.loading)

        expenses.emit(emptyList())

        assertFalse(vm.state.value.loading)
        assertEquals(0, vm.state.value.monthCount)
    }
}
