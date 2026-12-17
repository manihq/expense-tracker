package io.github.manihq.expenseagent.ui.overview

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.manihq.expenseagent.ui.components.BudgetBar
import io.github.manihq.expenseagent.ui.components.BudgetLevel
import io.github.manihq.expenseagent.ui.components.CategoryIcon
import io.github.manihq.expenseagent.ui.components.SectionHeader
import io.github.manihq.expenseagent.ui.components.TwoLineText
import io.github.manihq.expenseagent.ui.components.budgetColor
import io.github.manihq.expenseagent.ui.components.groupedItemShape
import io.github.manihq.expenseagent.ui.theme.AmountStyle

/** Stateful entry point: owns the ViewModel and lifecycle-aware collection. */
@Composable
fun OverviewRoute(viewModel: OverviewViewModel = viewModel(factory = OverviewViewModel.Factory)) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }

    // ACTION_CREATE_DOCUMENT: the user picks where the file goes (Drive, Downloads, another app).
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) viewModel.export { context.contentResolver.openOutputStream(uri, "wt") }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                when (event) {
                    is OverviewEvent.Deleted -> {
                        val result = snackbar.showSnackbar(
                            message = "Deleted ${event.expense.note}",
                            actionLabel = "Undo",
                            duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) viewModel.restore(event.expense)
                    }
                    OverviewEvent.Saved -> snackbar.showSnackbar("Expense updated")
                    is OverviewEvent.Exported ->
                        snackbar.showSnackbar("Exported ${event.count} expense${if (event.count == 1) "" else "s"}")
                    OverviewEvent.ExportFailed -> snackbar.showSnackbar("Couldn't write the CSV file")
                }
            }
        }
    }

    OverviewScreen(
        state = state,
        snackbar = snackbar,
        actions = OverviewActions(
            onExpenseClick = { editingId = it },
            onDelete = viewModel::delete,
            onExport = { exporter.launch("penny-expenses-${viewModel.currentDate()}.csv") },
            onShowOlder = viewModel::showOlder,
        ),
    )

    val editing = editingId?.let { id -> state.days.firstNotNullOfOrNull { day -> day.rows.firstOrNull { it.id == id } } }
    if (editing != null) {
        ExpenseEditSheet(
            expense = editing.expense,
            today = viewModel.currentDate(),
            onSave = {
                viewModel.save(it)
                editingId = null
            },
            onDelete = {
                viewModel.delete(editing.id)
                editingId = null
            },
            onDismiss = { editingId = null },
        )
    } else if (editingId != null && !state.loading) {
        // The expense was deleted (e.g. by Penny) while its sheet was open.
        LaunchedEffect(editingId) { editingId = null }
    }
}

/** User actions from the Overview screen. Defaults do nothing, for previews and screenshots. */
data class OverviewActions(
    val onExpenseClick: (Long) -> Unit = {},
    val onDelete: (Long) -> Unit = {},
    val onExport: () -> Unit = {},
    val onShowOlder: () -> Unit = {},
)

private enum class OverviewItem { HERO, HEADER, CATEGORY, EXPENSE, EMPTY }

/** Stateless screen: renders [state] only, so it previews and tests without a ViewModel. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OverviewScreen(
    state: OverviewUiState,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    actions: OverviewActions = OverviewActions(),
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            LargeTopAppBar(
                title = { Text("Overview") },
                actions = {
                    if (state.expenseCount > 0) {
                        IconButton(onClick = actions.onExport) {
                            Icon(Icons.Filled.Share, contentDescription = "Export as CSV")
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { padding ->
        if (state.loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { LoadingIndicator() }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item(key = "hero", contentType = OverviewItem.HERO) { HeroCard(state) }

            if (state.categories.isNotEmpty()) {
                item(key = "budgets-header", contentType = OverviewItem.HEADER) {
                    SectionHeader("Budgets & categories", trailing = "This month")
                }
                // One lazy item per row (stable keys + content types) instead of a Column inside a
                // single item: rows are measured lazily and reused, and an update to one row
                // doesn't recompose the others.
                itemsIndexed(
                    state.categories,
                    key = { _, row -> "cat-${row.category.name}" },
                    contentType = { _, _ -> OverviewItem.CATEGORY },
                ) { index, row ->
                    CategoryRowItem(row, Modifier.animateItem(), index, state.categories.size)
                }
            }

            if (state.days.isEmpty()) {
                item(key = "expenses-header", contentType = OverviewItem.HEADER) { SectionHeader("Expenses") }
                item(key = "empty", contentType = OverviewItem.EMPTY) { EmptyHint() }
            } else {
                state.days.forEach { day ->
                    item(key = "day-${day.date.toEpochDay()}", contentType = OverviewItem.HEADER) {
                        SectionHeader(day.label, Modifier.animateItem(), trailing = day.totalText)
                    }
                    itemsIndexed(
                        day.rows,
                        key = { _, row -> "exp-${row.id}" },
                        contentType = { _, _ -> OverviewItem.EXPENSE },
                    ) { index, row ->
                        SwipeableExpenseItem(row, Modifier.animateItem(), index, day.rows.size, actions)
                    }
                }
                if (state.hasOlder) {
                    item(key = "older", contentType = OverviewItem.HEADER) {
                        Box(Modifier.fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.Center) {
                            TextButton(onClick = actions.onShowOlder) { Text("Show older expenses") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroCard(state: OverviewUiState) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val brush = remember(primary, secondary) { Brush.linearGradient(listOf(primary, secondary)) }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(brush)
            .padding(24.dp),
    ) {
        Column {
            Text("Spent in ${state.monthLabel}", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            Text(state.monthTotalText, color = Color.White, style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeroPill("Today ${state.todayTotalText}")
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
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(Color.White.copy(alpha = 0.18f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun CategoryRowItem(row: CategoryRow, modifier: Modifier, index: Int, count: Int) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = groupedItemShape(index, count),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryIcon(row.category, size = 40.dp)
                Spacer(Modifier.width(16.dp))
                Text(row.category.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(row.spentText, style = AmountStyle)
                    if (row.limitText != null) {
                        Text(row.limitText, style = MaterialTheme.typography.labelSmall, color = budgetColor(row.level))
                    }
                }
            }
            if (row.level != BudgetLevel.NONE) BudgetBar(row.fraction, row.level)
        }
    }
}

/**
 * Swipe right-to-left to delete (the snackbar offers Undo); tap to edit. TalkBack users get a
 * "Delete" custom action, since swiping isn't available to them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableExpenseItem(row: ExpenseRow, modifier: Modifier, index: Int, count: Int, actions: OverviewActions) {
    val shape = groupedItemShape(index, count)
    val dismissState = rememberSwipeToDismissBoxState()
    val onDelete by rememberUpdatedState(actions.onDelete)
    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) onDelete(row.id)
    }
    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            }
        },
    ) {
        ExpenseItem(
            row,
            Modifier.semantics {
                customActions = listOf(CustomAccessibilityAction("Delete") { onDelete(row.id); true })
            },
            shape,
            onClick = { actions.onExpenseClick(row.id) },
        )
    }
}

@Composable
private fun ExpenseItem(row: ExpenseRow, modifier: Modifier, shape: Shape, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            CategoryIcon(row.category)
            Spacer(Modifier.width(16.dp))
            TwoLineText(row.title, row.subtitle, Modifier.weight(1f))
            Text(row.amountText, style = AmountStyle)
        }
    }
}

@Composable
private fun EmptyHint() {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("🧾", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(8.dp))
            Text("No expenses yet", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(
                "Head to Penny and try \"Log $12 coffee and croissant\".",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
