package io.github.manihq.expenseagent.ui.overview

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.manihq.expenseagent.domain.Category
import io.github.manihq.expenseagent.domain.Expense
import io.github.manihq.expenseagent.ui.components.friendlyDate
import java.time.LocalDate

private const val DAY_MILLIS = 86_400_000L

/**
 * Bottom sheet for editing one expense: amount, category, date and note. The currency stays
 * the expense's own. Fields are checked with [OverviewViewModel.validateEdit], the same rules
 * the agent's tools use, before [onSave] gets the edited expense.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseEditSheet(
    expense: Expense,
    today: LocalDate,
    onSave: (Expense) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Keyed by id so reopening the sheet for another expense starts from that expense's values.
    var amountText by rememberSaveable(expense.id) { mutableStateOf(expense.amount.decimal.toPlainString()) }
    var note by rememberSaveable(expense.id) { mutableStateOf(expense.note) }
    var category by rememberSaveable(expense.id) { mutableStateOf(expense.category) }
    var epochDay by rememberSaveable(expense.id) { mutableStateOf(expense.date.toEpochDay()) }
    var errors by remember(expense.id) { mutableStateOf(EditCheck.Invalid()) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Edit expense", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })

            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text("Amount") },
                suffix = { Text(expense.amount.currency) },
                isError = errors.amountError != null,
                supportingText = errors.amountError?.let { msg -> @Composable { Text(msg) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Description") },
                isError = errors.noteError != null,
                supportingText = errors.noteError?.let { msg -> @Composable { Text(msg) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Category", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Category.entries.forEach { c ->
                        FilterChip(
                            selected = c == category,
                            onClick = { category = c },
                            label = { Text("${c.emoji} ${c.label}") },
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = { pickingDate = true }) {
                    Icon(Icons.Filled.DateRange, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(friendlyDate(LocalDate.ofEpochDay(epochDay), today))
                }
                errors.dateError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Delete")
                }
                Button(
                    onClick = {
                        when (val check = OverviewViewModel.validateEdit(expense, amountText, category, note, LocalDate.ofEpochDay(epochDay), today)) {
                            is EditCheck.Ok -> if (check.expense == expense) onDismiss() else onSave(check.expense)
                            is EditCheck.Invalid -> errors = check
                        }
                    },
                ) { Text("Save") }
            }
        }
    }

    if (pickingDate) {
        val todayDay = today.toEpochDay()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = epochDay * DAY_MILLIS,
            selectableDates = remember(todayDay) {
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean = Math.floorDiv(utcTimeMillis, DAY_MILLIS) <= todayDay
                    override fun isSelectableYear(year: Int): Boolean = year <= today.year
                }
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { epochDay = Math.floorDiv(it, DAY_MILLIS) }
                        pickingDate = false
                    },
                ) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("Cancel") } },
        ) {
            DatePicker(state = pickerState)
        }
    }
}
