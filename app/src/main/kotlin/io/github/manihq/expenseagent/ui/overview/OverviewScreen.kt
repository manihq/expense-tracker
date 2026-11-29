package io.github.manihq.expenseagent.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.ui.components.BudgetBar
import io.github.manihq.expenseagent.ui.components.CategoryIcon
import io.github.manihq.expenseagent.ui.components.SectionHeader
import io.github.manihq.expenseagent.ui.components.TwoLineText
import io.github.manihq.expenseagent.ui.components.budgetColor
import io.github.manihq.expenseagent.ui.components.friendlyDate
import io.github.manihq.expenseagent.ui.theme.AmountStyle
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun OverviewRoute(viewModel: OverviewViewModel = viewModel(factory = OverviewViewModel.Factory)) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    OverviewScreen(state)
}

@Composable
fun OverviewScreen(state: OverviewUiState) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        item { HeroCard(state) }

        if (state.categories.isNotEmpty()) {
            item { SectionHeader("Budgets & categories", trailing = "This month") }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        state.categories.forEach { row -> CategoryRowItem(row) }
                    }
                }
            }
        }

        item { SectionHeader("Recent", trailing = if (state.recent.isEmpty()) null else "${state.recent.size} latest") }
        if (state.recent.isEmpty() && !state.loading) {
            item { EmptyHint() }
        } else {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        state.recent.forEach { ExpenseItem(it) }
                    }
                }
            }
        }
        item { Spacer(Modifier.padding(12.dp)) }
    }
}

@Composable
private fun HeroCard(state: OverviewUiState) {
    val monthName = state.month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())
    Box(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)))
            .padding(22.dp),
    ) {
        Column {
            Text("Spent in $monthName", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.padding(2.dp))
            Text(state.monthTotal.format(), color = Color.White, style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.padding(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HeroPill("Today ${state.todayTotal.format()}")
                HeroPill("${state.monthCount} expense${if (state.monthCount == 1) "" else "s"}")
            }
        }
    }
}

@Composable
private fun HeroPill(text: String) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(Color.White.copy(alpha = 0.18f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun CategoryRowItem(row: CategoryRow) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryIcon(row.category, size = 36.dp)
            Spacer(Modifier.width(12.dp))
            Text(row.category.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(row.spent.format(), style = AmountStyle)
                row.budget?.let {
                    Text("of ${it.monthlyLimit.format()}", style = MaterialTheme.typography.labelSmall, color = budgetColor(row.status))
                }
            }
        }
        if (row.budget != null) BudgetBar(row.status)
    }
}

@Composable
private fun ExpenseItem(expense: Expense) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CategoryIcon(expense.category)
        Spacer(Modifier.width(12.dp))
        TwoLineText(expense.note, "${expense.category.label} · ${friendlyDate(expense.date)}", Modifier.weight(1f))
        Text("−${expense.amount.format()}", style = AmountStyle)
    }
}

@Composable
private fun EmptyHint() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("🧾", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.padding(4.dp))
            Text("No expenses yet", style = MaterialTheme.typography.titleMedium)
            Text(
                "Head to Penny and try \"Log $12 coffee and croissant\".",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
