package io.github.manihq.expenseagent.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.ui.theme.WarningColor
import io.github.manihq.expenseagent.ui.theme.color
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How close a category is to its budget, reduced to what the UI needs to pick a colour. */
enum class BudgetLevel { NONE, OK, NEAR, OVER }

val BudgetStatus.level: BudgetLevel
    get() = when (this) {
        BudgetStatus.NoBudget -> BudgetLevel.NONE
        is BudgetStatus.CurrencyMismatch -> BudgetLevel.NONE
        is BudgetStatus.WithinBudget -> BudgetLevel.OK
        is BudgetStatus.NearLimit -> BudgetLevel.NEAR
        is BudgetStatus.Exceeded -> BudgetLevel.OVER
    }

/** Emoji on a soft tile in the category's colour. Decorative: the row's text names the category. */
@Composable
fun CategoryIcon(category: Category, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size / 3.2f))
            .background(category.color.copy(alpha = 0.16f))
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Text(category.emoji, fontSize = (size.value * 0.48f).sp)
    }
}

/** Round gradient avatar for the assistant. The brush is cached per colour pair. */
@Composable
fun PennyAvatar(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val brush = remember(primary, secondary) { Brush.linearGradient(listOf(primary, secondary)) }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(brush)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Text("P", color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp)
    }
}

@Composable
fun budgetColor(level: BudgetLevel): Color = when (level) {
    BudgetLevel.OVER -> MaterialTheme.colorScheme.error
    BudgetLevel.NEAR -> WarningColor
    else -> MaterialTheme.colorScheme.primary
}

@Composable
fun BudgetBar(fraction: Float, level: BudgetLevel, modifier: Modifier = Modifier) =
    ProgressBar(fraction, budgetColor(level), modifier)

@Composable
fun ProgressBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        // Lambda form: the value is read in the draw phase, so progress changes skip recomposition.
        progress = { fraction.coerceIn(0f, 1f) },
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp),
        color = color,
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        strokeCap = StrokeCap.Round,
        gapSize = 4.dp,
    )
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 24.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun TwoLineText(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
fun VerticalSpace(height: Dp) = Spacer(Modifier.height(height))

/**
 * Expressive "segmented" list shape: the first and last items of a group get the large
 * outer corners, inner items get small corners, and items sit 2dp apart.
 */
@Composable
fun groupedItemShape(index: Int, count: Int): Shape {
    val outer = MaterialTheme.shapes.large
    val inner = CornerSize(4.dp)
    return remember(index, count, outer) {
        when {
            count == 1 -> outer
            index == 0 -> outer.copy(bottomStart = inner, bottomEnd = inner)
            index == count - 1 -> outer.copy(topStart = inner, topEnd = inner)
            else -> outer.copy(all = inner)
        }
    }
}

/** Pure formatting helper; called from ViewModels on the Default dispatcher, not in composition. */
fun friendlyDate(date: LocalDate, today: LocalDate = LocalDate.now()): String = when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> if (date.year == today.year) date.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault()))
    else date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))
}
