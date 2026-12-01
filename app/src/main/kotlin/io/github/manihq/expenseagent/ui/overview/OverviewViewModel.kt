package io.github.manihq.expenseagent.ui.overview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.manihq.expenseagent.ExpenseAgentApp
import io.github.manihq.expenseagent.domain.Budget
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.BudgetValidator
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.domain.ExpenseRepository
import io.github.manihq.expenseagent.domain.Money
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.YearMonth

data class CategoryRow(val category: Category, val spent: Money, val budget: Budget?, val status: BudgetStatus)

data class OverviewUiState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.now(),
    val monthTotal: Money = Money.zero("USD"),
    val todayTotal: Money = Money.zero("USD"),
    val monthCount: Int = 0,
    val categories: List<CategoryRow> = emptyList(),
    val recent: List<Expense> = emptyList(),
)

class OverviewViewModel(
    repository: ExpenseRepository,
    currency: Flow<String>,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    val state: StateFlow<OverviewUiState> =
        combine(repository.observeExpenses(), repository.observeBudgets(), currency) { expenses, budgets, code ->
            build(expenses, budgets, code)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OverviewUiState())

    internal fun build(expenses: List<Expense>, budgets: List<Budget>, currency: String): OverviewUiState {
        val now = today()
        val month = YearMonth.from(now)
        val thisMonth = expenses.filter { YearMonth.from(it.date) == month && it.amount.currency == currency }
        fun sum(list: List<Expense>) = list.fold(Money.zero(currency)) { acc, e -> acc + e.amount }

        val spentByCategory = thisMonth.groupBy { it.category }.mapValues { (_, list) -> sum(list) }
        val budgetByCategory = budgets.filter { it.monthlyLimit.currency == currency }.associateBy { it.category }
        val rows = (spentByCategory.keys + budgetByCategory.keys).map { category ->
            val spent = spentByCategory[category] ?: Money.zero(currency)
            val budget = budgetByCategory[category]
            CategoryRow(category, spent, budget, BudgetValidator.check(spent, budget))
        }.sortedWith(compareByDescending<CategoryRow> { it.budget != null }.thenByDescending { it.spent.minor })

        return OverviewUiState(
            loading = false,
            month = month,
            monthTotal = sum(thisMonth),
            todayTotal = sum(thisMonth.filter { it.date == now }),
            monthCount = thisMonth.size,
            categories = rows,
            recent = expenses.sortedWith(compareByDescending<Expense> { it.date }.thenByDescending { it.id }).take(15),
        )
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as ExpenseAgentApp).container
                OverviewViewModel(container.expenses, container.settings.settings.map { it.currency })
            }
        }
    }
}
