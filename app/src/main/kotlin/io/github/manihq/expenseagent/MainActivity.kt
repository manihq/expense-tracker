package io.github.manihq.expenseagent

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.manihq.expenseagent.ui.ExpenseAgentAppUi
import io.github.manihq.expenseagent.ui.MainViewModel
import io.github.manihq.expenseagent.ui.lock.BiometricGate
import io.github.manihq.expenseagent.ui.theme.ExpenseAgentTheme

// FragmentActivity (not ComponentActivity) because BiometricPrompt hosts a fragment.
class MainActivity : FragmentActivity() {
    private val viewModel: MainViewModel by viewModels { MainViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            ExpenseAgentTheme(dynamicColor = state.dynamicColor) {
                BiometricGate(enabled = state.requireUnlock) {
                    ExpenseAgentAppUi()
                }
            }
        }
    }
}
