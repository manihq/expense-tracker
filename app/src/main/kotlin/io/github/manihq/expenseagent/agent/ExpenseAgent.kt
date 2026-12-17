package io.github.manihq.expenseagent.agent

import io.github.manihq.expenseagent.domain.BudgetStatus
import io.github.manihq.expenseagent.domain.Money
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDate
import java.util.Locale

/**
 * Runs one conversational turn.
 *
 * With a configured model, it streams the reply, executes any tool calls the model makes,
 * feeds their results back and repeats until the model answers in plain text (bounded by
 * [maxRounds]). Without one, [LocalIntentParser] resolves the request on-device.
 *
 * Tool calls get a deterministic source id (`<turnId>#<n>`), so retrying a turn that was
 * interrupted (process death, network error) never records the same expense twice.
 *
 * The turn itself (prompt building, intent parsing, tool-call accumulation and argument
 * validation) runs on [computeDispatcher]; network and database work hop to IO inside the
 * client and repository. Collectors receive events on their own dispatcher (Main in the UI).
 */
class ExpenseAgent(
    private val llm: LlmClient,
    private val tools: ExpenseTools,
    private val parser: LocalIntentParser,
    private val today: () -> LocalDate,
    private val defaultCurrency: () -> String,
    private val maxRounds: Int = 5,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Formats money in replies; the device locale, read per turn so a language change applies at once. */
    private val locale: () -> Locale = { Locale.getDefault() },
) {

    fun respond(turnId: String, history: List<ChatMessage>, userText: String): Flow<AgentEvent> = flow {
        val outcomes = mutableListOf<ToolOutcome>()
        try {
            if (llm.isConfigured) runWithModel(turnId, history, userText, outcomes) else runOffline(turnId, userText, outcomes)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(AgentEvent.Failed(e.message ?: e.javaClass.simpleName, outcomes.toList()))
        }
    }.flowOn(computeDispatcher)

    private suspend fun FlowCollector<AgentEvent>.runOffline(turnId: String, userText: String, outcomes: MutableList<ToolOutcome>) {
        val reply = when (val intent = parser.parse(userText)) {
            is LocalIntentParser.Intent.Tool -> {
                emit(AgentEvent.ToolStarted(intent.name))
                val outcome = tools.execute(intent.name, intent.argumentsJson, "$turnId#0")
                outcomes += outcome
                emit(AgentEvent.ToolFinished(outcome))
                describe(outcome)
            }
            LocalIntentParser.Intent.Unknown -> help()
        }
        emit(AgentEvent.TextDelta(reply))
        emit(AgentEvent.Completed(reply, outcomes.toList()))
    }

    private suspend fun FlowCollector<AgentEvent>.runWithModel(
        turnId: String,
        history: List<ChatMessage>,
        userText: String,
        outcomes: MutableList<ToolOutcome>,
    ) {
        val messages = mutableListOf<LlmMessage>(LlmMessage.System(systemPrompt()))
        history.takeLast(HISTORY_LIMIT).filter { it.complete && it.text.isNotBlank() }.forEach {
            messages += if (it.role == Role.USER) LlmMessage.User(it.text) else LlmMessage.Assistant(it.text)
        }
        messages += LlmMessage.User(userText)

        val reply = StringBuilder()
        var toolIndex = 0
        repeat(maxRounds) {
            val text = StringBuilder()
            val calls = ToolCallAccumulator()
            llm.stream(messages, tools.specs).collect { chunk ->
                when (chunk) {
                    is LlmChunk.Text -> {
                        text.append(chunk.delta)
                        emit(AgentEvent.TextDelta(chunk.delta))
                    }
                    is LlmChunk.ToolCallDelta -> calls.add(chunk)
                    is LlmChunk.Finished -> Unit
                }
            }
            reply.append(text)
            val toolCalls = calls.build()
            if (toolCalls.isEmpty()) {
                emit(AgentEvent.Completed(reply.toString().trim(), outcomes.toList()))
                return
            }
            messages += LlmMessage.Assistant(text.toString(), toolCalls)
            for (call in toolCalls) {
                emit(AgentEvent.ToolStarted(call.name))
                val outcome = tools.execute(call.name, call.argumentsJson, "$turnId#${toolIndex++}")
                outcomes += outcome
                emit(AgentEvent.ToolFinished(outcome))
                messages += LlmMessage.Tool(call.id, outcome.toJson())
            }
        }
        // The model kept calling tools; answer from what was done rather than loop forever.
        val fallback = outcomes.lastOrNull()?.let { describe(it) } ?: "I couldn't finish that request."
        emit(AgentEvent.TextDelta(fallback))
        emit(AgentEvent.Completed((reply.toString() + fallback).trim(), outcomes.toList()))
    }

    private fun systemPrompt() = """
        You are Penny, a concise personal finance assistant inside an expense tracking app.
        Today is ${today()} (${today().dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}). The user's default currency is ${defaultCurrency()}.
        - When the user describes money they spent, call log_expense. Pick the closest category.
        - Use set_budget, get_spending_summary and undo_last_expense when asked.
        - To fix or remove an older entry, call edit_expense or delete_expense. Describe it with match
          (words from its note) and on_date, or its id. If the result says several match, ask which one.
        - Never invent amounts. If the amount is missing or ambiguous, ask a short question instead.
        - After tools run, confirm in one or two short sentences and mention budget warnings.
        - Do not give investment, tax or legal advice.
    """.trimIndent()

    private fun describe(outcome: ToolOutcome, loc: Locale = locale()): String = when (outcome) {
        is ToolOutcome.ExpenseLogged -> {
            val e = outcome.expense
            val base = "Logged ${e.amount.format(loc)} for ${e.note.replaceFirstChar { it.lowercase() }} under ${e.category.label}" +
                if (e.date != today()) " on ${e.date}." else "."
            base + when (val b = outcome.budget) {
                is BudgetStatus.Exceeded -> " Heads up: you're over your ${e.category.label} budget (${b.spent.format(loc)} of ${b.limit.format(loc)})."
                is BudgetStatus.NearLimit -> " You've used ${(b.spent.minor * 100 / b.limit.minor)}% of your ${e.category.label} budget."
                is BudgetStatus.CurrencyMismatch ->
                    " Your ${e.category.label} budget is in ${b.limit.currency}, so this ${b.spentCurrency} expense wasn't checked against it."
                else -> ""
            }
        }
        is ToolOutcome.BudgetSet -> "Set your ${outcome.category.label} budget to ${outcome.limit.format(loc)} a month."
        is ToolOutcome.Summary -> {
            val s = outcome.summary
            val others = s.otherCurrencies.values.takeIf { it.isNotEmpty() }
                ?.joinToString(prefix = " Not included because they're in other currencies: ", postfix = ".") { it.format(loc) }
                .orEmpty()
            if (s.count == 0) {
                (if (others.isEmpty()) "No expenses recorded for that period yet." else "Nothing in ${s.total.currency} for that period.") + others
            } else {
                val top = s.byCategory.maxByOrNull { it.value.minor }
                "You've spent ${s.total.format(loc)} across ${s.count} expense${if (s.count == 1) "" else "s"}" +
                    (top?.let { ", mostly on ${it.key.label} (${it.value.format(loc)})." } ?: ".") + others
            }
        }
        is ToolOutcome.Undone -> outcome.expense?.let { "Removed \"${it.note}\" (${it.amount.format(loc)})." } ?: "There's nothing to undo."
        is ToolOutcome.Deleted -> outcome.expense.let { "Deleted \"${it.note}\" (${it.amount.format(loc)}, ${it.date})." }
        is ToolOutcome.Edited -> {
            val a = outcome.after
            "Updated \"${a.note}\": ${a.amount.format(loc)} under ${a.category.label} on ${a.date}." +
                if (outcome.budget is BudgetStatus.Exceeded) " You're now over your ${a.category.label} budget." else ""
        }
        is ToolOutcome.Rejected -> "I couldn't do that: ${outcome.reason}."
    }

    companion object {
        const val HISTORY_LIMIT = 12
    }

    /** Offline help, with example amounts in the user's currency and locale. */
    internal fun help(): String {
        val loc = locale()
        val currency = defaultCurrency().takeIf(Money::isValidCurrency) ?: "USD"
        fun amount(major: Long) = Money(major * pow10(Money.fractionDigits(currency)), currency).format(loc)
        return """
            I can log expenses, set budgets, summarise your spending and fix entries. Try:
            • "Log ${amount(45)} lunch with client"
            • "Set my food budget to ${amount(300)}"
            • "How much did I spend this week?"
            • "Remove yesterday's uber"
        """.trimIndent()
    }

    private fun pow10(n: Int): Long = (0 until n).fold(1L) { acc, _ -> acc * 10 }
}
