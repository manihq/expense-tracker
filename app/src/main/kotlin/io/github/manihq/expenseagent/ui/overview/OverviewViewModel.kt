package io.github.manihq.expenseagent.ui.overview

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.manihq.expenseagent.ExpenseAgentApp
import io.github.manihq.expenseagent.core.AppDispatchers
import io.github.manihq.expenseagent.core.DefaultAppDispatchers
import io.github.manihq.expenseagent.domain.Budget
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.BudgetValidator
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.AmountParser
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.ExpenseCsv
import io.github.manihq.expenseagent.domain.ExpenseRepository
import io.github.manihq.expenseagent.domain.ExpenseRules
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.domain.MoneyFormatter
import io.github.manihq.expenseagent.domain.fraction
import io.github.manihq.expenseagent.ui.components.BudgetLevel
import io.github.manihq.expenseagent.ui.components.friendlyDate
import io.github.manihq.expenseagent.ui.components.level
import io.github.manihq.performanceguard.PerformanceGuard
import java.io.OutputStream
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One budget/category row, with every string pre-formatted so composition does no formatting. */
@Immutable
data class CategoryRow(
    val category: Category,
    val spent: Money,
    val budget: Budget?,
    val status: BudgetStatus,
    val spentText: String,
    val limitText: String?,
    val fraction: Float,
    val level: BudgetLevel,
)

@Immutable
data class ExpenseRow(
    val id: Long,
    val category: Category,
    val title: String,
    val subtitle: String,
    val amountText: String,
    /** The stored record, so the edit sheet can open with its values. */
    val expense: Expense,
)

/** Expenses logged for one day, newest first, under a "Today" / "Mon, 24 Nov" header. */
@Immutable
data class DayGroup(
    val date: LocalDate,
    val label: String,
    /** The day's total in the default currency; null when the day mixes currencies. */
    val totalText: String?,
    val rows: List<ExpenseRow>,
)

/** One-shot results of user actions, shown as snackbars. */
sealed interface OverviewEvent {
    data class Deleted(val expense: Expense) : OverviewEvent
    data object Saved : OverviewEvent
    data class Exported(val count: Int) : OverviewEvent
    data object ExportFailed : OverviewEvent
}

/** Result of checking the edit sheet's fields. */
sealed interface EditCheck {
    data class Ok(val expense: Expense) : EditCheck
    data class Invalid(val amountError: String? = null, val noteError: String? = null, val dateError: String? = null) : EditCheck
}

@Immutable
data class OverviewUiState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.now(),
    val monthLabel: String = "",
    val monthTotal: Money = Money.zero("USD"),
    val monthTotalText: String = "",
    val todayTotal: Money = Money.zero("USD"),
    val todayTotalText: String = "",
    val monthCount: Int = 0,
    val categories: List<CategoryRow> = emptyList(),
    /** Every expense, grouped by day, newest day first. */
    val days: List<DayGroup> = emptyList(),
    val expenseCount: Int = 0,
    /** True when older days exist beyond [days]; "Show older" loads the next page. */
    val hasOlder: Boolean = false,
)

/**
 * Aggregates expenses and budgets for the Overview tab.
 *
 * The heavy part (filtering, grouping, sorting and `NumberFormat` currency formatting for
 * every row) runs on [AppDispatchers.default]. `stateIn(viewModelScope)` then delivers the
 * finished, immutable state on the main thread, where Compose reads it.
 */
class OverviewViewModel(
    private val repository: ExpenseRepository,
    currency: Flow<String>,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    /** How many of the newest expenses the list shows (whole days, so it can be a few more). */
    private val visibleLimit = MutableStateFlow(PAGE_SIZE)

    val state: StateFlow<OverviewUiState> =
        combine(
            repository.observeExpenses(),
            repository.observeBudgets(),
            currency.distinctUntilChanged(),
            visibleLimit,
        ) { expenses, budgets, code, limit ->
            build(expenses, budgets, code, limit)
        }
            .flowOn(dispatchers.default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OverviewUiState())

    private val _events = Channel<OverviewEvent>(Channel.BUFFERED)
    val events: Flow<OverviewEvent> = _events.receiveAsFlow()

    fun currentDate(): LocalDate = today()

    fun showOlder() = visibleLimit.update { it + PAGE_SIZE }

    /** Swipe-to-delete or the sheet's Delete button. The snackbar offers [restore]. */
    fun delete(id: Long) {
        viewModelScope.launch {
            repository.delete(id)?.let { _events.send(OverviewEvent.Deleted(it)) }
        }
    }

    /** Undo for [delete]: stores the expense again, with its original source id. */
    fun restore(expense: Expense) {
        viewModelScope.launch { repository.add(expense.copy(id = 0)) }
    }

    fun save(expense: Expense) {
        viewModelScope.launch {
            if (repository.update(expense) != null) _events.send(OverviewEvent.Saved)
        }
    }

    /**
     * Writes every expense as CSV to the document the user picked. [open] opens its stream
     * (a ContentResolver call), so it runs on IO together with the write.
     */
    fun export(open: () -> OutputStream?) {
        viewModelScope.launch {
            val event = try {
                val expenses = repository.observeExpenses().first()
                val csv = withContext(dispatchers.default) { ExpenseCsv.write(expenses) }
                withContext(dispatchers.io) {
                    val stream = open() ?: error("Could not open the export file")
                    stream.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                }
                OverviewEvent.Exported(expenses.size)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OverviewEvent.ExportFailed
            }
            _events.send(event)
        }
    }

    /** The first page, as the screen opens. Timed by the performance check. */
    @PerformanceGuard
    internal fun build(expenses: List<Expense>, budgets: List<Budget>, currency: String): OverviewUiState =
        build(expenses, budgets, currency, PAGE_SIZE)

    internal fun build(expenses: List<Expense>, budgets: List<Budget>, currency: String, limit: Int): OverviewUiState {
        val now = today()
        val money = MoneyFormatter()
        val month = YearMonth.from(now)
        val thisMonth = expenses.filter { YearMonth.from(it.date) == month && it.amount.currency == currency }
        fun sum(list: List<Expense>) = list.fold(Money.zero(currency)) { acc, e -> acc + e.amount }

        val spentByCategory = thisMonth.groupBy { it.category }.mapValues { (_, list) -> sum(list) }
        // Budgets in another currency (e.g. set before the default currency changed) stay visible,
        // marked as not comparable, instead of disappearing.
        val budgetByCategory = budgets.associateBy { it.category }
        val rows = (spentByCategory.keys + budgetByCategory.keys).map { category ->
            val spent = spentByCategory[category] ?: Money.zero(currency)
            val budget = budgetByCategory[category]
            val status = BudgetValidator.check(spent, budget)
            CategoryRow(
                category = category,
                spent = spent,
                budget = budget,
                status = status,
                spentText = spent.format(),
                limitText = budget?.let {
                    if (status is BudgetStatus.CurrencyMismatch) "${it.monthlyLimit.format()} budget · different currency"
                    else "of ${it.monthlyLimit.format()}"
                },
                fraction = status.fraction,
                level = status.level,
            )
        }.sortedWith(compareByDescending<CategoryRow> { it.budget != null }.thenByDescending { it.spent.minor })

        // Whole days, newest first, until the page is full, so a day's total always covers the day.
        val byDay = expenses
            .sortedWith(compareByDescending<Expense> { it.date }.thenByDescending { it.id })
            .groupBy { it.date } // keeps the sorted order
        var shown = 0
        val visibleDays = byDay.entries.takeWhile { (_, list) -> (shown < limit).also { shown += list.size } }
        val days = visibleDays.map { (date, list) ->
            DayGroup(
                date = date,
                label = friendlyDate(date, now),
                totalText = if (list.all { it.amount.currency == currency }) money.format(sum(list)) else null,
                rows = list.map { e ->
                    ExpenseRow(
                        id = e.id,
                        category = e.category,
                        title = e.note,
                        subtitle = e.category.label,
                        amountText = "−${money.format(e.amount)}",
                        expense = e,
                    )
                },
            )
        }

        val monthTotal = sum(thisMonth)
        val todayTotal = sum(thisMonth.filter { it.date == now })
        return OverviewUiState(
            loading = false,
            month = month,
            monthLabel = month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()),
            monthTotal = monthTotal,
            monthTotalText = monthTotal.format(),
            todayTotal = todayTotal,
            todayTotalText = todayTotal.format(),
            monthCount = thisMonth.size,
            categories = rows,
            days = days,
            expenseCount = expenses.size,
            hasOlder = visibleDays.size < byDay.size,
        )
    }

    companion object {
        /** Expenses per page of the list. */
        const val PAGE_SIZE = 50

        /**
         * Checks the edit sheet's fields with the same rules the agent's tools use, and returns
         * the edited expense (same id, currency and source id) or what to fix.
         */
        fun validateEdit(
            original: Expense,
            amountText: String,
            category: Category,
            note: String,
            date: LocalDate,
            today: LocalDate,
        ): EditCheck {
            val parsed = AmountParser.parse(amountText)
            val checked = parsed?.let { ExpenseRules.amount(it, original.amount.currency) }
            val amount = (checked as? ExpenseRules.AmountCheck.Ok)?.money ?: original.amount
            val amountError = when (checked) {
                null -> "Enter an amount, e.g. 12.50"
                is ExpenseRules.AmountCheck.Ok -> null
                is ExpenseRules.AmountCheck.Error -> checked.reason.replaceFirstChar { it.uppercase() }
            }
            val noteError = if (note.isBlank()) "Add a short description" else null
            val dateError = ExpenseRules.dateError(date, today)?.replaceFirstChar { it.uppercase() }
            if (amountError != null || noteError != null || dateError != null) return EditCheck.Invalid(amountError, noteError, dateError)
            return EditCheck.Ok(original.copy(amount = amount, category = category, note = ExpenseRules.note(note), date = date))
        }


        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as ExpenseAgentApp).container
                OverviewViewModel(container.expenses, container.settings.settings.map { it.currency }, container.dispatchers)
            }
        }
    }
}
