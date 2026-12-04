package io.github.manihq.expenseagent.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.ExpenseTools
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.agent.ToolOutcome
import io.github.manihq.expenseagent.data.settings.AppSettings
import io.github.manihq.expenseagent.fakes.InMemoryExpenseRepository
import io.github.manihq.expenseagent.fakes.TestAppDispatchers
import io.github.manihq.expenseagent.ui.chat.ChatScreen
import io.github.manihq.expenseagent.ui.chat.ChatUiMapper
import io.github.manihq.expenseagent.ui.chat.ChatUiState
import io.github.manihq.expenseagent.ui.overview.OverviewScreen
import io.github.manihq.expenseagent.ui.overview.OverviewUiState
import io.github.manihq.expenseagent.ui.overview.OverviewViewModel
import io.github.manihq.expenseagent.ui.settings.SettingsActions
import io.github.manihq.expenseagent.ui.settings.SettingsScreen
import io.github.manihq.expenseagent.ui.settings.SettingsUiState
import io.github.manihq.expenseagent.ui.theme.ExpenseAgentTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.util.Locale

/**
 * Renders the real Compose screens with realistic sample data and saves PNGs for the README.
 *
 * The sample data goes through the production code paths (ExpenseTools for validation and
 * budget checks, ChatUiMapper and OverviewViewModel.build for formatting), so the images show
 * what the app actually renders. Skipped unless requested:
 *
 *     ./gradlew testDebugUnitTest --tests '*ReadmeScreenshots*' -Pscreenshots=true
 *
 * Output: app/build/screenshots/{chat,overview,settings}-{light,dark}.png
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-w400dp-h860dp-xhdpi", application = Application::class)
class ReadmeScreenshots {

    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 4)
    private val repository = InMemoryExpenseRepository()
    private val tools = ExpenseTools(repository, { today }, { "USD" })
    private val outDir = File("build/screenshots")

    @Before
    fun setUp() {
        assumeTrue("set -Pscreenshots=true to render README screenshots", System.getProperty("penny.screenshots") == "true")
        Locale.setDefault(Locale.US)
        outDir.mkdirs()
    }

    @Test
    fun chat() {
        val sample = seed()
        val messages = listOf(
            user("u1", "Set my food budget to \$100"),
            assistant("u1", "Set your Food & dining budget to \$100 a month.", sample.budgetSet),
            user("u2", "Log \$45 lunch with client"),
            assistant(
                "u2",
                "Logged \$45 for lunch with client under Food & dining. You've used 85% of your Food & dining budget.",
                sample.lunch,
            ),
            user("u3", "How much did I spend this week?"),
            assistant("u3", summaryText(sample.summary), sample.summary),
        ).map { ChatUiMapper.message(it, today) }
        val state = ChatUiState(messages = messages, assistantMode = AppSettings.DEFAULT_MODEL)
        capture("chat", Tab.ASSISTANT) { ChatScreen(state, onInputChange = {}, onSend = {}, onRetry = {}) }
    }

    @Test
    fun overview() {
        seed()
        val state = overviewState()
        capture("overview", Tab.OVERVIEW) { OverviewScreen(state) }
    }

    @Test
    fun settings() {
        val settings = AppSettings(apiKey = "sk-demo-not-a-real-key", requireUnlock = true)
        val state = SettingsUiState(saved = settings, draft = settings)
        val actions = SettingsActions({}, {}, {}, {}, {}, {}, {}, {}, {})
        capture("settings", Tab.SETTINGS) { SettingsScreen(state, SnackbarHostState(), actions) }
    }

    // --- rendering -----------------------------------------------------------------------

    private fun capture(name: String, tab: Tab, screen: @Composable () -> Unit) {
        // setContent may only be called once per test, so the theme is switched through state.
        val dark = mutableStateOf(false)
        compose.setContent {
            ExpenseAgentTheme(darkTheme = dark.value) {
                AppScaffold(selected = tab, onSelect = {}) { screen() }
            }
        }
        save("$name-light")
        dark.value = true
        save("$name-dark")
    }

    private fun save(fileName: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(outDir, "$fileName.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // --- sample data ---------------------------------------------------------------------

    private class Sample(val budgetSet: ToolOutcome, val lunch: ToolOutcome, val summary: ToolOutcome.Summary)

    /** A believable week, logged through ExpenseTools so validation and budgets really run. */
    private fun seed(): Sample = runBlocking {
        var n = 0
        suspend fun call(tool: String, args: String) = tools.execute(tool, args, "seed#${n++}")
        suspend fun log(amount: String, category: String, note: String, date: LocalDate) =
            call(ExpenseTools.LOG_EXPENSE, """{"amount": $amount, "category": "$category", "note": "$note", "date": "$date"}""")

        val budgetSet = call(ExpenseTools.SET_BUDGET, """{"category": "FOOD", "amount": 100}""")
        call(ExpenseTools.SET_BUDGET, """{"category": "TRANSPORT", "amount": 60}""")
        call(ExpenseTools.SET_BUDGET, """{"category": "ENTERTAINMENT", "amount": 50}""")
        call(ExpenseTools.SET_BUDGET, """{"category": "SHOPPING", "amount": 150}""")

        log("28", "FOOD", "Groceries", today.minusDays(3))
        log("24.50", "TRANSPORT", "Uber to the airport", today.minusDays(2))
        log("4.75", "FOOD", "Coffee", today.minusDays(2))
        log("65", "ENTERTAINMENT", "Concert tickets", today.minusDays(1))
        log("20", "TRANSPORT", "Metro card top-up", today.minusDays(1))
        log("89", "SHOPPING", "Headphones", today.minusDays(1))
        log("12.30", "HEALTH", "Pharmacy", today)
        log("7.25", "FOOD", "Breakfast", today)
        val lunch = log("45", "FOOD", "Lunch with client", today)
        val summary = call(ExpenseTools.SPENDING_SUMMARY, """{"period": "WEEK"}""") as ToolOutcome.Summary
        Sample(budgetSet, lunch, summary)
    }

    private fun overviewState(): OverviewUiState {
        val vm = OverviewViewModel(repository, flowOf("USD"), TestAppDispatchers(Dispatchers.Unconfined), today = { today })
        return vm.build(repository.expenses.value, repository.budgets.value, "USD")
    }

    private fun summaryText(outcome: ToolOutcome.Summary): String {
        val s = outcome.summary
        val top = s.byCategory.maxBy { it.value.minor }
        return "You've spent ${s.total.format(Locale.US)} across ${s.count} expenses this week, " +
            "mostly on ${top.key.label} (${top.value.format(Locale.US)})."
    }

    private fun user(id: String, text: String) = ChatMessage(id, Role.USER, text, createdAt = 0)

    private fun assistant(userId: String, text: String, outcome: ToolOutcome) =
        ChatMessage("$userId:reply", Role.ASSISTANT, text, createdAt = 0, outcomes = listOf(outcome))
}
