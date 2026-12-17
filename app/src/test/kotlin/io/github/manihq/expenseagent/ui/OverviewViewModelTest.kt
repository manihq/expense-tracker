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
import io.github.manihq.expenseagent.ui.overview.EditCheck
import io.github.manihq.expenseagent.ui.overview.OverviewEvent
import kotlinx.coroutines.flow.first
import java.io.ByteArrayOutputStream
import java.io.IOException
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
        assertEquals(listOf(5L, 3L, 1L, 2L, 4L), state.days.flatMap { day -> day.rows.map { it.id } })
        assertEquals(listOf("Today", "Yesterday"), state.days.take(2).map { it.label })
        assertEquals(5, state.expenseCount)
        // Today mixes USD and INR, so it has no single total; yesterday is all USD.
        assertEquals(null, state.days[0].totalText)
        assertEquals(usd(40).format(), state.days[1].totalText)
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
        val day = state.days.single()
        assertEquals("Today", day.label)
        assertEquals(listOf("Uber"), day.rows.map { it.title })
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

    @Test
    fun `delete emits an event that can be undone`() = runTest(dispatcher) {
        val repository = InMemoryExpenseRepository()
        val vm = OverviewViewModel(repository, flowOf("USD"), TestAppDispatchers(dispatcher)) { today }
        val uber = repository.add(Expense(amount = usd(12), category = Category.TRANSPORT, note = "Uber", date = today, sourceId = "t#0"))

        vm.delete(uber.id)
        val event = vm.events.first() as OverviewEvent.Deleted
        assertTrue(repository.expenses.value.isEmpty())

        vm.restore(event.expense)
        val restored = repository.expenses.value.single()
        assertEquals("Uber", restored.note)
        assertEquals("t#0", restored.sourceId)
    }

    @Test
    fun `save updates the stored expense`() = runTest(dispatcher) {
        val repository = InMemoryExpenseRepository()
        val vm = OverviewViewModel(repository, flowOf("USD"), TestAppDispatchers(dispatcher)) { today }
        val lunch = repository.add(Expense(amount = usd(45), category = Category.FOOD, note = "Lunch", date = today))

        vm.save(lunch.copy(amount = usd(50), category = Category.WORK))

        assertEquals(OverviewEvent.Saved, vm.events.first())
        assertEquals(lunch.copy(amount = usd(50), category = Category.WORK), repository.expenses.value.single())
    }

    @Test
    fun `edit sheet fields use the tool rules`() {
        val lunch = Expense(3, usd(45), Category.FOOD, "Lunch", today, "t#0")
        fun check(amount: String, note: String = "Lunch", date: LocalDate = today) =
            OverviewViewModel.validateEdit(lunch, amount, Category.WORK, note, date, today)

        val ok = check("12,50", note = "  client lunch ") as EditCheck.Ok
        assertEquals(Expense(3, Money(1250, "USD"), Category.WORK, "Client lunch", today, "t#0"), ok.expense)

        assertTrue((check("abc") as EditCheck.Invalid).amountError != null)
        assertTrue((check("0") as EditCheck.Invalid).amountError != null)
        assertTrue((check("0.001") as EditCheck.Invalid).amountError != null)
        assertTrue((check("5000000") as EditCheck.Invalid).amountError != null)
        assertTrue((check("5", note = " ") as EditCheck.Invalid).noteError != null)
        assertTrue((check("5", date = today.plusDays(1)) as EditCheck.Invalid).dateError != null)
    }

    @Test
    fun `export writes every expense as csv`() = runTest(dispatcher) {
        val repository = InMemoryExpenseRepository()
        val vm = OverviewViewModel(repository, flowOf("USD"), TestAppDispatchers(dispatcher)) { today }
        repository.add(Expense(amount = usd(12), category = Category.TRANSPORT, note = "Uber", date = today))
        repository.add(Expense(amount = Money(25000, "INR"), category = Category.FOOD, note = "Thali, extra rice", date = today.minusDays(2)))
        val out = ByteArrayOutputStream()

        vm.export { out }

        assertEquals(OverviewEvent.Exported(2), vm.events.first())
        assertEquals(
            "date,amount,currency,category,note\r\n" +
                "2026-11-27,250.00,INR,Food & dining,\"Thali, extra rice\"\r\n" +
                "2026-11-29,12.00,USD,Transport,Uber\r\n",
            out.toString(Charsets.UTF_8.name()),
        )

        vm.export { throw IOException("disk full") }
        assertEquals(OverviewEvent.ExportFailed, vm.events.first())
    }

    @Test
    fun `the list shows whole days a page at a time`() {
        val vm = OverviewViewModel(InMemoryExpenseRepository(), flowOf("USD"), TestAppDispatchers(dispatcher)) { today }
        // 70 days with one expense each, plus a second expense on the 50th newest day.
        val expenses = (0L until 70L).map { d -> Expense(d + 1, usd(1), Category.FOOD, "Day $d", today.minusDays(d)) } +
            Expense(100, usd(2), Category.FOOD, "Second", today.minusDays(49))

        val first = vm.build(expenses, emptyList(), "USD")
        assertEquals(50, first.days.size)
        assertEquals(2, first.days.last().rows.size) // the 50th day is shown whole
        assertTrue(first.hasOlder)
        assertEquals(71, first.expenseCount)

        val all = vm.build(expenses, emptyList(), "USD", OverviewViewModel.PAGE_SIZE * 2)
        assertEquals(70, all.days.size)
        assertFalse(all.hasOlder)
    }
}
