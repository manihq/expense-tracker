package io.github.manihq.expenseagent.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.manihq.expenseagent.agent.ToolOutcome
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.ui.components.BudgetBar
import io.github.manihq.expenseagent.ui.components.CategoryIcon
import io.github.manihq.expenseagent.ui.components.ProgressBar
import io.github.manihq.expenseagent.ui.components.TwoLineText
import io.github.manihq.expenseagent.ui.components.budgetColor
import io.github.manihq.expenseagent.ui.components.friendlyDate
import io.github.manihq.expenseagent.ui.theme.AmountStyle
import io.github.manihq.expenseagent.ui.theme.color

/** The structured record behind an agent action, rendered under the reply. */
@Composable
fun OutcomeCard(outcome: ToolOutcome, modifier: Modifier = Modifier) {
    when (outcome) {
        is ToolOutcome.ExpenseLogged -> ResultCard(modifier) {
            val e = outcome.expense
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryIcon(e.category)
                Spacer(Modifier.width(12.dp))
                TwoLineText(e.note, "${e.category.label} · ${friendlyDate(e.date)}", Modifier.weight(1f))
                Text(e.amount.format(), style = AmountStyle)
            }
            BudgetLine(outcome.budget)
        }
        is ToolOutcome.BudgetSet -> ResultCard(modifier) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryIcon(outcome.category)
                Spacer(Modifier.width(12.dp))
                TwoLineText("${outcome.category.label} budget", "Monthly limit", Modifier.weight(1f))
                Text(outcome.limit.format(), style = AmountStyle)
            }
        }
        is ToolOutcome.Summary -> ResultCard(modifier) {
            val s = outcome.summary
            Text("Total spent", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(s.total.format(), style = MaterialTheme.typography.headlineSmall)
            val top = s.byCategory.entries.sortedByDescending { it.value.minor }.take(3)
            if (top.isNotEmpty()) {
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    top.forEach { (category, amount) -> SummaryRow(category, amount.format(), amount.minor.toFloat() / s.total.minor.coerceAtLeast(1)) }
                }
            }
        }
        is ToolOutcome.Undone -> outcome.expense?.let { e ->
            ResultCard(modifier) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CategoryIcon(e.category, size = 32.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Removed ${e.note}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(e.amount.format(), style = AmountStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        is ToolOutcome.Rejected -> Unit // the reply text already explains it
    }
}

@Composable
private fun ResultCard(modifier: Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder(),
    ) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}

@Composable
private fun BudgetLine(status: BudgetStatus) {
    val (spent, limit) = when (status) {
        is BudgetStatus.WithinBudget -> status.spent to status.limit
        is BudgetStatus.NearLimit -> status.spent to status.limit
        is BudgetStatus.Exceeded -> status.spent to status.limit
        BudgetStatus.NoBudget -> return
    }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BudgetBar(status)
        val label = when (status) {
            is BudgetStatus.Exceeded -> "Over budget · ${spent.format()} of ${limit.format()}"
            is BudgetStatus.NearLimit -> "Almost there · ${spent.format()} of ${limit.format()}"
            else -> "${spent.format()} of ${limit.format()} this month"
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = budgetColor(status), fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SummaryRow(category: Category, amount: String, share: Float) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(category.emoji)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(category.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(amount, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
            ProgressBar(share, category.color)
        }
    }
}
