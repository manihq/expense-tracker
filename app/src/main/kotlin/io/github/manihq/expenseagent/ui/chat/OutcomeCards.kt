package io.github.manihq.expenseagent.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.manihq.expenseagent.ui.components.BudgetBar
import io.github.manihq.expenseagent.ui.components.BudgetLevel
import io.github.manihq.expenseagent.ui.components.CategoryIcon
import io.github.manihq.expenseagent.ui.components.ProgressBar
import io.github.manihq.expenseagent.ui.components.TwoLineText
import io.github.manihq.expenseagent.ui.components.budgetColor
import io.github.manihq.expenseagent.ui.theme.AmountStyle
import io.github.manihq.expenseagent.ui.theme.color

/**
 * The structured record behind an agent action, rendered under the reply. Takes the
 * pre-formatted [OutcomeUi], so there is no currency or date formatting during composition.
 */
@Composable
fun OutcomeCard(outcome: OutcomeUi, modifier: Modifier = Modifier) {
    when (outcome) {
        is OutcomeUi.ExpenseLogged -> ResultCard(modifier) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryIcon(outcome.category)
                Spacer(Modifier.width(12.dp))
                TwoLineText(outcome.title, outcome.subtitle, Modifier.weight(1f))
                Text(outcome.amountText, style = AmountStyle)
            }
            outcome.budget?.let { BudgetLine(it) }
        }
        is OutcomeUi.BudgetSet -> ResultCard(modifier) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryIcon(outcome.category)
                Spacer(Modifier.width(12.dp))
                TwoLineText(outcome.title, "Monthly limit", Modifier.weight(1f))
                Text(outcome.amountText, style = AmountStyle)
            }
        }
        is OutcomeUi.Summary -> ResultCard(modifier) {
            Text("Total spent", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(outcome.totalText, style = MaterialTheme.typography.headlineSmall)
            if (outcome.top.isNotEmpty()) {
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    outcome.top.forEach { row -> SummaryRow(row) }
                }
            }
            outcome.otherCurrenciesText?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        is OutcomeUi.Undone -> ResultCard(modifier) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryIcon(outcome.category, size = 32.dp)
                Spacer(Modifier.width(12.dp))
                Text(outcome.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(outcome.amountText, style = AmountStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ResultCard(modifier: Modifier, content: @Composable () -> Unit) {
    OutlinedCard(
        // One focusable unit for TalkBack instead of a stop on every text fragment.
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun BudgetLine(budget: BudgetLineUi) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (budget.level != BudgetLevel.NONE) BudgetBar(budget.fraction, budget.level)
        Text(budget.label, style = MaterialTheme.typography.labelMedium, color = budgetColor(budget.level), fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SummaryRow(row: SummaryRowUi) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(row.category.emoji)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(row.category.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(row.amountText, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
            ProgressBar(row.share, row.category.color)
        }
    }
}
