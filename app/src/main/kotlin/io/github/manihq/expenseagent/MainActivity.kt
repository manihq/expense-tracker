package io.github.manihq.expenseagent

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.manihq.expenseagent.ui.ExpenseAgentAppUi
import io.github.manihq.expenseagent.ui.lock.BiometricGate
import io.github.manihq.expenseagent.ui.theme.ExpenseAgentTheme

// FragmentActivity (not ComponentActivity) because BiometricPrompt hosts a fragment.
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val settings = (application as ExpenseAgentApp).container.settings.settings
        setContent {
            val current by settings.collectAsStateWithLifecycle()
            ExpenseAgentTheme {
                BiometricGate(enabled = current.requireUnlock) {
                    ExpenseAgentAppUi()
                }
            }
        }
    }
}
