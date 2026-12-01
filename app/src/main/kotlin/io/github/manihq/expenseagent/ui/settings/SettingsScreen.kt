package io.github.manihq.expenseagent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun SettingsRoute(viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Collect one-shot events only while visible, so none are consumed in the background.
    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                snackbar.showSnackbar(
                    when (event) {
                        SettingsEvent.Saved -> "Settings saved"
                        SettingsEvent.ConversationCleared -> "Conversation cleared"
                    },
                )
            }
        }
    }
    SettingsScreen(
        state = state,
        snackbar = snackbar,
        actions = SettingsActions(
            onApiKeyChange = viewModel::onApiKeyChange,
            onBaseUrlChange = viewModel::onBaseUrlChange,
            onModelChange = viewModel::onModelChange,
            onCurrencyChange = viewModel::onCurrencyChange,
            onSave = viewModel::save,
            onDiscard = viewModel::discardChanges,
            onRequireUnlock = viewModel::setRequireUnlock,
            onDynamicColor = viewModel::setDynamicColor,
            onClearConversation = viewModel::clearConversation,
        ),
    )
}

/** Groups the screen's callbacks so the stateless screen keeps a short, stable signature. */
data class SettingsActions(
    val onApiKeyChange: (String) -> Unit,
    val onBaseUrlChange: (String) -> Unit,
    val onModelChange: (String) -> Unit,
    val onCurrencyChange: (String) -> Unit,
    val onSave: () -> Unit,
    val onDiscard: () -> Unit,
    val onRequireUnlock: (Boolean) -> Unit,
    val onDynamicColor: (Boolean) -> Unit,
    val onClearConversation: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(state: SettingsUiState, snackbar: SnackbarHostState, actions: SettingsActions) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var showKey by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val draft = state.draft

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { LargeTopAppBar(title = { Text("Settings") }, scrollBehavior = scrollBehavior) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsCard("Language model", "Any OpenAI-compatible endpoint works: OpenAI, Groq, OpenRouter, Ollama. Leave the key empty to use on-device mode.") {
                ApiKeyField(
                    value = draft.apiKey,
                    onValueChange = actions.onApiKeyChange,
                    showKey = showKey,
                    onToggleShow = { showKey = !showKey },
                )
                OutlinedTextField(
                    value = draft.baseUrl,
                    onValueChange = actions.onBaseUrlChange,
                    label = { Text("Base URL") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(draft.model, actions.onModelChange, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }

            SettingsCard("Preferences", null) {
                OutlinedTextField(
                    value = draft.currency,
                    onValueChange = actions.onCurrencyChange,
                    label = { Text("Default currency (ISO code)") },
                    singleLine = true,
                    isError = !state.currencyValid,
                    supportingText = { Text(if (state.currencyValid) "For example USD, EUR or INR" else "Use a 3-letter code") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = actions.onDiscard,
                    enabled = state.hasChanges && !state.saving,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) { Text("Discard") }
                Button(
                    onClick = actions.onSave,
                    enabled = state.canSave,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) { Text(if (state.saving) "Saving…" else "Save changes") }
            }

            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    ToggleRow(
                        icon = Icons.Filled.Lock,
                        title = "Require unlock",
                        subtitle = "Fingerprint, face or device PIN when opening the app",
                        checked = state.saved.requireUnlock,
                        onCheckedChange = actions.onRequireUnlock,
                    )
                    if (state.dynamicColorAvailable) {
                        ToggleRow(
                            icon = Icons.Filled.Star,
                            title = "Wallpaper colours",
                            subtitle = "Use Material You dynamic colour from your wallpaper",
                            checked = state.saved.dynamicColor,
                            onCheckedChange = actions.onDynamicColor,
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = { confirmClear = true },
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text("Clear conversation")
            }
            Text(
                "Expenses, budgets and the conversation are stored only on this device. With a model configured, your messages are sent to that provider.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (confirmClear) {
        // Destructive and not undoable, so M3 guidance calls for an explicit confirmation.
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            icon = { Icon(Icons.Filled.Delete, contentDescription = null) },
            title = { Text("Clear conversation?") },
            text = { Text("Your chat with Penny will be deleted. Logged expenses and budgets are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    actions.onClearConversation()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Secure field (no clipboard copy, obfuscated by the platform) on the state-based text field
 * API. The field owns its TextFieldState; edits flow up to the ViewModel draft, and draft
 * resets (save/discard) flow back down.
 */
@Composable
private fun ApiKeyField(value: String, onValueChange: (String) -> Unit, showKey: Boolean, onToggleShow: () -> Unit) {
    val state = rememberTextFieldState(value)
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(state) {
        // Only real edits go up; echoing the initial value would create a draft from defaults.
        snapshotFlow { state.text.toString() }.collect { if (it != currentValue) currentOnValueChange(it) }
    }
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    OutlinedSecureTextField(
        state = state,
        label = { Text("API key") },
        textObfuscationMode = if (showKey) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        trailingIcon = { TextButton(onClick = onToggleShow) { Text(if (showKey) "Hide" else "Show") } },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Whole row is the touch target (≥48dp) and is announced as a switch. */
@Composable
private fun ToggleRow(icon: ImageVector, title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    ListItem(
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Text(title)
    }
}

@Composable
private fun SettingsCard(title: String, description: String?, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}
