# Penny: AI expense agent for Android

[![build](https://github.com/manihq/expense-tracker/actions/workflows/build.yml/badge.svg)](https://github.com/manihq/expense-tracker/actions/workflows/build.yml)

Penny is a conversational expense tracker. You type what you spent the way you'd say it,
and an LLM agent turns it into a structured, categorised record, checks it against your
budget and answers questions about your spending.

```text
You    Log $45 lunch with client
Penny  Logged $45 for lunch with client under Food & dining.
       You've used 85% of your Food & dining budget.
       ┌──────────────────────────────────────────────┐
       │ 🍜  Lunch with client                   $45  │
       │     Food & dining · Today                    │
       │     ██████████████████████░░░░  $85 of $100  │
       └──────────────────────────────────────────────┘
```

**Kotlin · Jetpack Compose · Material 3 Expressive · LLM tool calling · Kotlin Flow · Room · DataStore ·
BiometricPrompt · OkHttp SSE · MockK · JUnit**

---

## Features

- **Natural-language logging.** "Spent 12.50 on Uber yesterday", "₹250 movie tickets 2 days ago",
  "coffee 4.75". Amount, currency, category, note and date are extracted into a typed record.
- **Agent with tools.** The model can log expenses, set monthly budgets, summarise spending,
  undo the last entry, and edit or delete any earlier one ("remove yesterday's uber",
  "change the coffee to $5"). Every tool call is validated before it touches the database.
- **Expense list.** Overview lists every expense grouped by day, a page at a time. Swipe to
  delete (with Undo) or tap to edit the amount, category, date and description.
- **CSV export.** Export all expenses to a CSV file anywhere the system file picker can save
  (Drive, Downloads, another app).
- **Budget validation.** Each new expense is checked against the category's month-to-date
  budget and the reply warns when you're close to or over the limit.
- **Streaming replies.** Responses render token by token from server-sent events through a
  Kotlin `Flow`, with a typing indicator and a live "Logging expense…" status while tools run.
- **Locale-aware replies.** Amounts in Penny's replies and in the help text are formatted
  with the device locale (for example `12,50 €` in German).
- **Works offline.** Without an API key (or without a network), an on-device intent parser
  handles the common requests, so the app is useful from the first launch.
- **Offline-first storage.** Expenses, budgets and the whole conversation live in Room.
  Result cards are stored with their messages, so the chat looks the same after a restart.
- **State recovery.** If the app is killed or the network drops mid-reply, the unfinished turn
  is detected on launch and can be retried. Tool calls are idempotent, so a retry never
  logs the same expense twice.
- **Biometric lock.** The app opens behind `BiometricPrompt` (fingerprint, face or device
  PIN), and locks again when it goes to the background.
- **Any OpenAI-compatible model.** OpenAI, Groq, OpenRouter, Together, or a local Ollama /
  LM Studio server. Set the base URL, model and key in Settings.

## Screens

| Penny (chat) | Overview | Settings |
|---|---|---|
| <img src="docs/screenshots/chat-light.png" width="260" alt="Chat: a budget being set, an expense logged with a budget warning, and a weekly summary"> | <img src="docs/screenshots/overview-light.png" width="260" alt="Overview: month-to-date total, budget progress per category and recent expenses"> | <img src="docs/screenshots/settings-light.png" width="260" alt="Settings: model endpoint, API key, currency and security options"> |
| <img src="docs/screenshots/chat-dark.png" width="260" alt="Chat in the dark theme"> | <img src="docs/screenshots/overview-dark.png" width="260" alt="Overview in the dark theme"> | <img src="docs/screenshots/settings-dark.png" width="260" alt="Settings in the dark theme"> |
| Message bubbles with a streaming cursor, structured result cards under each reply, suggestion chips on first launch, retry for unfinished turns | Gradient month-to-date card, budget progress per category (amber near the limit, red when over), recent expenses | Model endpoint, key and model; default currency; biometric lock; clear conversation |

The screenshots are rendered from the real Compose screens by
[`ReadmeScreenshots`](app/src/test/kotlin/io/github/manihq/expenseagent/ui/ReadmeScreenshots.kt)
(Robolectric, sample data passed through `ExpenseTools` and the ViewModels). To refresh them:

```bash
./gradlew testDebugUnitTest --tests '*ReadmeScreenshots*' -Pscreenshots=true
cp app/build/screenshots/*.png docs/screenshots/
```

CI also uploads them on every run as the `readme-screenshots` artifact.

Light and dark themes use a custom emerald/indigo palette, and every category has its own
emoji and accent colour.

Each CI run publishes a debug APK as a build artifact (`penny-debug-apk`) if you'd like to
try it without building.

---

## How it works

```text
 "Log $45 lunch with client"
            │
            ▼
   ChatViewModel ── saves the user message (Room) ──────────────────────────────┐
            │                                                                   │
            ▼                                                                   │
   ExpenseAgent.respond(turnId, history, text): Flow<AgentEvent>                │
            │                                                                   │
            ├─ model configured? ── no ──► LocalIntentParser ──┐                │
            │                                                  │                │
            ▼ yes                                              ▼                │
   LlmClient.stream(messages, toolSpecs)              ExpenseTools.execute()    │
     OkHttp + SSE → LlmChunk(Text | ToolCallDelta)      validate → Room          │
            │                                          → BudgetValidator         │
            ├─ text deltas ──────────► AgentEvent.TextDelta ──► UI streams it   │
            └─ tool calls ──► ExpenseTools ──► result JSON back to the model ──┐ │
                              (loop until a plain-text answer, max 5 rounds)   │ │
                                                                               ▼ ▼
                                                  AgentEvent.Completed ──► reply saved
```

### The agent loop

[`ExpenseAgent`](app/src/main/kotlin/io/github/manihq/expenseagent/agent/ExpenseAgent.kt)
sends the conversation and six tool definitions (JSON Schema) to the model:

| Tool | Does |
|---|---|
| `log_expense(amount, currency?, category, note, date?)` | Records an expense and returns the budget status |
| `set_budget(category, amount)` | Sets a monthly limit |
| `get_spending_summary(period, category?)` | Totals by category for today, this week or this month |
| `undo_last_expense()` | Deletes the most recent entry |
| `edit_expense(id? \| match?, on_date?, amount?, currency?, category?, note?, date?)` | Changes the given fields of one earlier expense |
| `delete_expense(id? \| match?, on_date?)` | Deletes one earlier expense |

`edit_expense` and `delete_expense` find the expense by id, or by words from its note (`match`)
on a given day or within the last 90 days. When more than one expense matches, nothing is
changed: the result lists the candidates with their ids and the model asks the user which one.

Tool-call fragments arrive spread over many stream chunks; `ToolCallAccumulator` rebuilds
them. Results go back to the model as compact JSON, and the loop continues until the model
answers in text. Invalid arguments come back as `{"status":"error","reason":...}` so the
model can ask a follow-up question instead of guessing.

### Guardrails

The model is never trusted with the database directly. [`ExpenseTools`](app/src/main/kotlin/io/github/manihq/expenseagent/agent/ExpenseTools.kt)
rejects non-positive or absurd amounts (including ones that round to zero minor units),
currency codes that aren't ISO 4217, future dates and malformed JSON, maps unknown
categories to *Other*, and stores money as integer minor units (`Money(4500, "USD")`), never
as floating point. The system prompt tells the model to ask rather than invent missing
amounts, and not to give investment, tax or legal advice.

### Idempotency and recovery

Each tool call gets a deterministic source id, `<turnId>#<n>`, stored in a unique column.
Re-running a turn (after a crash, a dropped connection or a manual retry) produces the same
ids, so `INSERT ... ON CONFLICT IGNORE` returns the existing row instead of a duplicate.
The user message is saved before the agent runs and the reply only when it finishes, so an
unanswered message on launch means "this turn didn't complete" and the UI offers a retry.

### Offline mode

[`LocalIntentParser`](app/src/main/kotlin/io/github/manihq/expenseagent/agent/LocalIntentParser.kt)
covers the everyday phrasings with regular expressions and keyword maps: amounts with
symbols or codes (`$`, `€`, `£`, `₹`, `rs`, `usd`), thousands separators, "yesterday" and
"N days ago", budgets, summaries and undo. It produces the same tool calls the model would,
so both paths share validation, storage and the result cards.

---

## Project structure

```text
app/src/main/kotlin/io/github/manihq/expenseagent/
├── agent/            ExpenseAgent, ExpenseTools, LocalIntentParser, LLM abstractions,
│                     chat models, OutcomeCodec, ConversationStore (pure Kotlin)
├── domain/           Money, Category, Expense, Budget, BudgetValidator, repository interface
├── core/             Small JSON reader/writer, AppDispatchers (Main/Default/IO contract)
├── data/
│   ├── db/           Room entities, DAOs, database, repositories
│   ├── llm/          OpenAI-compatible protocol + streaming OkHttp client
│   └── settings/     DataStore preferences, Keystore-encrypted API key
├── ui/
│   ├── chat/         ChatScreen, result cards, ChatViewModel, UI models + mapper
│   ├── overview/     OverviewScreen, OverviewViewModel
│   ├── settings/     SettingsScreen, SettingsViewModel
│   ├── lock/         BiometricGate
│   ├── components/   Shared composables
│   ├── theme/        MaterialExpressiveTheme: colours, dynamic colour, motion, shapes
│   └── MainViewModel Theme/lock state for the activity
├── ExpenseAgentApp.kt   Application + manual dependency container
└── MainActivity.kt
```

The `agent` and `domain` packages have no Android dependencies, which keeps the core logic
fast to test on the JVM.

### UI architecture and threading

Each screen follows MVVM with unidirectional data flow: a stateful `*Route` collects one
immutable `*UiState` from its ViewModel with `collectAsStateWithLifecycle` and hands it to a
stateless `*Screen`; user actions go back up as ViewModel calls.

| Dispatcher | What runs there |
|---|---|
| **Main** | `StateFlow` publication (`viewModelScope`), Compose state, BiometricPrompt callbacks |
| **Default** | Building UI models: aggregating and sorting expenses, currency/date formatting, outcome-card mapping, JSON decode of stored cards, the agent turn (parsing, tool-call assembly, validation) |
| **IO** | Room queries and transactions, DataStore reads and writes, the streaming HTTP socket |

Dispatchers are injected through `AppDispatchers`, so tests run everything on one test dispatcher.

Compose performance: UI state classes are `@Immutable` and pre-formatted (no `NumberFormat`
in composition); lazy lists use stable keys and `contentType`; the chat uses `reverseLayout`
instead of scrolling on every streamed token; infinite animations write to `graphicsLayer`
so they redraw without recomposing; scroll-derived UI uses `derivedStateOf`; the activity
observes only the settings that affect the theme and lock.

## Tests

```bash
./gradlew testDebugUnitTest
```

| Suite | Covers |
|---|---|
| `ExpenseAgentIntegrationTest` | Full turns with a **MockK** model: intent → tool → streamed reply; multiple tool calls; rejected arguments fed back; offline fallback (model never called); network failure mid-turn and a retry that doesn't duplicate records; history filtering; the round limit |
| `ExpenseToolsTest` | Validation of hallucination-prone values, minor-unit money, idempotent inserts, budget thresholds per month, summaries, undo |
| `LocalIntentParserTest` | Amounts, currencies, categories, relative dates, budgets, summaries, small talk |
| `ChatViewModelTest` | Streaming into UI state, tool status, persistence order, retry of failed and restored turns (MockK agent) |
| `OpenAiStreamingTest` | Real HTTP against **MockWebServer**: SSE parsing, fragmented tool calls, request encoding, error mapping |
| `OverviewViewModelTest`, `OutcomeCodecTest` | Totals and budget rows, state published from repository flows, card persistence round trips |
| `ChatUiMapperTest` | Outcome → render-ready card mapping: stable keys, budget lines, summary shares |
| `ReadmeScreenshots` | Renders the chat, overview and settings screens (light and dark) to PNG with Robolectric; skipped unless `-Pscreenshots=true` |

## Run it

1. Open the project in a current Android Studio (with AGP 9.4 support), or run `./gradlew installDebug`.
2. The app starts in on-device mode. Try *"Log $45 lunch with client"*.
3. For the full agent, open **Settings** and enter an API key. Defaults:
   `https://api.openai.com/v1` and `gpt-4o-mini`. For a local model, point the base URL at
   your Ollama or LM Studio server (for example `http://10.0.2.2:11434/v1` from the emulator).

Requirements: JDK 17, Android SDK 37 (target 36), minSdk 26, Gradle 9.6 (wrapper included).

## Privacy

Expenses, budgets and the conversation are stored only on the device. When a model is
configured, chat messages and tool results are sent to that provider. The API key is
encrypted with AES-256-GCM using a key held in the Android Keystore, so the settings file on
its own (from a backup tool or a rooted device) doesn't reveal it. The app is excluded from
backups, and the UI sits behind the biometric lock.

## License

MIT
