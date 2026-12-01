package io.github.manihq.expenseagent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.manihq.expenseagent.ui.chat.ChatRoute
import io.github.manihq.expenseagent.ui.overview.OverviewRoute
import io.github.manihq.expenseagent.ui.settings.SettingsRoute

private enum class Tab(val label: String, val icon: ImageVector) {
    ASSISTANT("Penny", Icons.Filled.Face),
    OVERVIEW("Overview", Icons.Filled.Home),
    SETTINGS("Settings", Icons.Filled.Settings),
}

@Composable
fun ExpenseAgentAppUi() {
    var tab by rememberSaveable { mutableStateOf(Tab.ASSISTANT) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { tab = item },
                        icon = { Icon(item.icon, contentDescription = null) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when (tab) {
                Tab.ASSISTANT -> ChatRoute()
                Tab.OVERVIEW -> OverviewRoute()
                Tab.SETTINGS -> SettingsRoute()
            }
        }
    }
}
