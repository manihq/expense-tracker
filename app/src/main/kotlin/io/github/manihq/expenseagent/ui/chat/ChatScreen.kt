package io.github.manihq.expenseagent.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.manihq.expenseagent.agent.ExpenseTools
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.ui.components.PennyAvatar
import kotlinx.coroutines.launch

private val Suggestions = listOf(
    "Log $45 lunch with client",
    "Spent 12.50 on Uber yesterday",
    "Set my food budget to $300",
    "How much did I spend this week?",
)

@Composable
fun ChatRoute(viewModel: ChatViewModel = viewModel(factory = ChatViewModel.Factory)) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Method references to a stable ViewModel are stable, so they don't defeat skipping.
    ChatScreen(
        state = state,
        onInputChange = viewModel::onInputChange,
        onSend = viewModel::send,
        onRetry = viewModel::retry,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChatScreen(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val listState = rememberLazyListState()
    Scaffold(
        topBar = { ChatTopBar(state.assistantMode) },
        bottomBar = {
            Column(Modifier.imePadding()) {
                ChatStatus(
                    activeTool = state.activeTool,
                    thinking = state.thinking,
                    canRetry = state.canRetry && !state.responding,
                    onRetry = onRetry,
                )
                Composer(state.input, responding = state.responding, onInputChange, onSend)
            }
        },
        floatingActionButton = { JumpToLatest(listState) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (state.loadingHistory) {
                // Avoid flashing the empty state while the saved conversation is being read.
                LoadingIndicator(
                    Modifier
                        .align(Alignment.Center)
                        .semantics { contentDescription = "Loading conversation" },
                )
            } else if (state.messages.isEmpty()) {
                EmptyState(onSuggestion = onSend)
            } else {
                MessageList(state.messages, listState)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTopBar(assistantMode: String) {
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PennyAvatar()
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Penny", style = MaterialTheme.typography.titleMedium)
                    Text(assistantMode, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
    )
}

/**
 * Newest-first list with `reverseLayout`, so the latest message is pinned to the bottom by
 * the layout itself. Streaming tokens grow the bottom bubble without the per-token
 * `animateScrollToItem` calls the old version made (which janked and fought user scrolling).
 */
@Composable
private fun MessageList(messages: List<ChatMessageUi>, listState: LazyListState) {
    val newestFirst = remember(messages) { messages.asReversed() }
    val newestId = messages.lastOrNull()?.id
    // When a new message arrives and the user is already at the bottom, keep them there.
    LaunchedEffect(newestId) {
        if (listState.firstVisibleItemIndex <= 1) listState.animateScrollToItem(0)
    }
    LazyColumn(
        state = listState,
        reverseLayout = true,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(newestFirst, key = { it.id }, contentType = { it.role }) { message ->
            MessageRow(message, Modifier.animateItem())
        }
    }
}

@Composable
private fun JumpToLatest(listState: LazyListState) {
    val scope = rememberCoroutineScope()
    // derivedStateOf: recomposes only when the boolean flips, not on every scroll pixel.
    val visible by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
    AnimatedVisibility(visible = visible, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
        SmallFloatingActionButton(onClick = { scope.launch { listState.animateScrollToItem(0) } }) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Jump to latest message")
        }
    }
}

@Composable
private fun MessageRow(message: ChatMessageUi, modifier: Modifier = Modifier) {
    if (message.role == Role.USER) {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp),
                modifier = Modifier.widthIn(max = 320.dp),
            ) {
                Text(message.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            }
        }
    } else {
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            PennyAvatar(size = 28.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (message.text.isNotEmpty() || message.streaming) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(6.dp, 24.dp, 24.dp, 24.dp),
                        // Screen readers announce the finished reply rather than every token.
                        modifier = if (message.streaming) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    ) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Bottom) {
                            if (message.text.isEmpty()) TypingDots() else Text(message.text, style = MaterialTheme.typography.bodyLarge)
                            if (message.streaming && message.text.isNotEmpty()) BlinkingCursor()
                        }
                    }
                }
                message.outcomes.forEach { outcome -> key(outcome.key) { OutcomeCard(outcome) } }
            }
            Spacer(Modifier.width(24.dp))
        }
    }
}

@Composable
private fun EmptyState(onSuggestion: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        PennyAvatar(size = 72.dp)
        Spacer(Modifier.size(16.dp))
        Text("Hi, I'm Penny", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.size(6.dp))
        Text(
            "Tell me what you spent in plain words. I'll categorise it, check it against your budget and keep the books.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(20.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Suggestions.forEach { suggestion ->
                // Suggestion chips are the M3 component for dynamically generated prompts.
                SuggestionChip(onClick = { onSuggestion(suggestion) }, label = { Text(suggestion) })
            }
        }
    }
}

/** Waiting/tool progress and the retry affordance, above the composer. */
@Composable
private fun ChatStatus(activeTool: String?, thinking: Boolean, canRetry: Boolean, onRetry: () -> Unit) {
    AnimatedVisibility(visible = activeTool != null || thinking, enter = fadeIn(), exit = fadeOut()) {
        ToolIndicator(activeTool)
    }
    AnimatedVisibility(visible = canRetry) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = onRetry) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("The last reply didn't finish. Retry")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ToolIndicator(tool: String?) {
    val label = when (tool) {
        ExpenseTools.LOG_EXPENSE -> "Logging expense…"
        ExpenseTools.SET_BUDGET -> "Updating budget…"
        ExpenseTools.SPENDING_SUMMARY -> "Crunching numbers…"
        ExpenseTools.UNDO_LAST -> "Undoing…"
        null -> "Thinking…"
        else -> "Working…"
    }
    Row(
        Modifier
            .padding(start = 54.dp, bottom = 6.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Expressive shape-morphing indicator for short, indeterminate waits.
        LoadingIndicator(Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Composer(text: String, responding: Boolean, onInputChange: (String) -> Unit, onSend: (String) -> Unit) {
    val canSend = !responding && text.isNotBlank()
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = onInputChange,
                placeholder = { Text("Log $45 lunch with client") },
                modifier = Modifier.weight(1f),
                shape = CircleShape,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (canSend) onSend(text) }),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedBorderColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
            )
            Spacer(Modifier.width(8.dp))
            // Expressive shapes: the button morphs from round to square-ish while pressed.
            FilledIconButton(
                onClick = { onSend(text) },
                enabled = canSend,
                modifier = Modifier.size(56.dp),
                shapes = IconButtonDefaults.shapes(),
            ) {
                if (responding) {
                    // The button stays disabled until the reply lands; show that it is busy.
                    LoadingIndicator(
                        Modifier
                            .size(28.dp)
                            .semantics { contentDescription = "Waiting for Penny's reply" },
                    )
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }
}

/** Alpha is applied in graphicsLayer, so the 60fps animation only redraws, never recomposes. */
@Composable
private fun BlinkingCursor() {
    val alpha = rememberInfiniteTransition(label = "cursor").animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
        label = "cursorAlpha",
    )
    Text("▍", modifier = Modifier.graphicsLayer { this.alpha = alpha.value }, color = MaterialTheme.colorScheme.primary, fontSize = 16.sp)
}

@Composable
private fun TypingDots() {
    val transition = rememberInfiniteTransition(label = "typing")
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .padding(vertical = 6.dp)
            .semantics { contentDescription = "Penny is typing" },
    ) {
        repeat(3) { index ->
            val alpha = transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(450, delayMillis = index * 150), RepeatMode.Reverse),
                label = "dot$index",
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(7.dp).graphicsLayer { this.alpha = alpha.value },
            ) {}
        }
    }
}
