package io.github.manihq.expenseagent

import android.app.Application
import io.github.manihq.expenseagent.agent.ExpenseAgent
import io.github.manihq.expenseagent.agent.ExpenseTools
import io.github.manihq.expenseagent.agent.LocalIntentParser
import io.github.manihq.expenseagent.core.AppDispatchers
import io.github.manihq.expenseagent.core.DefaultAppDispatchers
import io.github.manihq.expenseagent.data.db.AppDatabase
import io.github.manihq.expenseagent.data.db.RoomConversationStore
import io.github.manihq.expenseagent.data.db.RoomExpenseRepository
import io.github.manihq.expenseagent.data.llm.OpenAiCompatibleClient
import io.github.manihq.expenseagent.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class ExpenseAgentApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Manual dependency wiring; small enough that a DI framework would add more than it saves. */
class AppContainer(app: Application, val dispatchers: AppDispatchers = DefaultAppDispatchers) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

    // Room opens the database file lazily on its first query, which already runs on IO.
    private val database = AppDatabase.create(app)

    val settings = SettingsRepository(app, scope, dispatchers)
    val expenses = RoomExpenseRepository(database, dispatchers)
    val conversation = RoomConversationStore(database.messages(), dispatchers)

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val today = { LocalDate.now() }
    private val currency = { settings.settings.value.currency }

    val agent = ExpenseAgent(
        llm = OpenAiCompatibleClient(http, dispatchers.io) { settings.settings.value },
        tools = ExpenseTools(expenses, today, currency),
        parser = LocalIntentParser(today),
        today = today,
        defaultCurrency = currency,
        computeDispatcher = dispatchers.default,
    )
}
