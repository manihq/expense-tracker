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
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.ExpenseRepository
import io.github.manihq.expenseagent.domain.Money
import io.github.manihq.expenseagent.domain.fraction
import io.github.manihq.expenseagent.ui.components.BudgetLevel
import io.github.manihq.expenseagent.ui.components.friendlyDate
import io.github.manihq.expenseagent.ui.components.level
import io.github.manihq.performanceguard.PerformanceGuard
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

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
)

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
    val recent: List<ExpenseRow> = emptyList(),
)

/**
 * Aggregates expenses and budgets for the Overview tab.
 *
 * The heavy part (filtering, grouping, sorting and `NumberFormat` currency formatting for
 * every row) runs on [AppDispatchers.default]. `stateIn(viewModelScope)` then delivers the
 * finished, immutable state on the main thread, where Compose reads it.
 */
class OverviewViewModel(
    repository: ExpenseRepository,
    currency: Flow<String>,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    val state: StateFlow<OverviewUiState> =
        combine(repository.observeExpenses(), repository.observeBudgets(), currency.distinctUntilChanged()) { expenses, budgets, code ->
            build(expenses, budgets, code)
        }
            .flowOn(dispatchers.default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OverviewUiState())

    @PerformanceGuard
    internal fun build(expenses: List<Expense>, budgets: List<Budget>, currency: String): OverviewUiState {
        val now = today()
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

        val recent = expenses
            .sortedWith(compareByDescending<Expense> { it.date }.thenByDescending { it.id })
            .take(RECENT_LIMIT)
            .map { e ->
                ExpenseRow(
                    id = e.id,
                    category = e.category,
                    title = e.note,
                    subtitle = "${e.category.label} · ${friendlyDate(e.date, now)}",
                    amountText = "−${e.amount.format()}",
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
            recent = recent,
        )
    }

    companion object {
        const val RECENT_LIMIT = 15

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as ExpenseAgentApp).container
                OverviewViewModel(container.expenses, container.settings.settings.map { it.currency }, container.dispatchers)
            }
        }
    }
}
