package io.github.manihq.expenseagent.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.manihq.expenseagent.ui.chat.ChatRoute
import io.github.manihq.expenseagent.ui.overview.OverviewRoute
import io.github.manihq.expenseagent.ui.settings.SettingsRoute

internal enum class Tab(val label: String, val selectedIcon: ImageVector, val icon: ImageVector) {
    ASSISTANT("Penny", Icons.Filled.Face, Icons.Outlined.Face),
    OVERVIEW("Overview", Icons.Filled.Home, Icons.Outlined.Home),
    SETTINGS("Settings", Icons.Filled.Settings, Icons.Outlined.Settings),
}

/** The running app: the shell wired to the real, ViewModel-backed screens. */
@Composable
fun ExpenseAgentAppUi() {
    var tab by rememberSaveable { mutableStateOf(Tab.ASSISTANT) }
    // Keeps each tab's saveable UI state (scroll positions, dialogs, toggles) when switching tabs.
    val tabState = rememberSaveableStateHolder()
    AppScaffold(selected = tab, onSelect = { tab = it }) { current ->
        tabState.SaveableStateProvider(current.name) {
            when (current) {
                Tab.ASSISTANT -> ChatRoute()
                Tab.OVERVIEW -> OverviewRoute()
                Tab.SETTINGS -> SettingsRoute()
            }
        }
    }
}

/**
 * App shell: Material 3 Expressive short navigation bar (filled icon when selected, outlined
 * otherwise, per M3 guidance). Each screen owns its own Scaffold and top app bar, so the
 * shell only reserves room for the bar and leaves the status-bar inset to the screens.
 *
 * Stateless, so previews and the README screenshot test can render it with sample screens.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AppScaffold(selected: Tab, onSelect: (Tab) -> Unit, content: @Composable (Tab) -> Unit) {
    val motion = MaterialTheme.motionScheme
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            ShortNavigationBar {
                Tab.entries.forEach { item ->
                    val isSelected = selected == item
                    ShortNavigationBarItem(
                        selected = isSelected,
                        onClick = { onSelect(item) },
                        icon = { Icon(if (isSelected) item.selectedIcon else item.icon, contentDescription = null) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        AnimatedContent(
            targetState = selected,
            transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            label = "tab",
        ) { current -> content(current) }
    }
}
