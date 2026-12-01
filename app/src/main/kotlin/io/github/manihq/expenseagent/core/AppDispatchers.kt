package io.github.manihq.expenseagent.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The app's threading contract, injected rather than hard-coded so tests can swap in a
 * single test dispatcher.
 *
 * - [main]: UI state and anything that touches views or Compose state. ViewModels publish
 *   their `StateFlow`s here (via `viewModelScope`, which is `Main.immediate`).
 * - [default]: CPU-bound work: building UI models, aggregating/sorting expenses, JSON
 *   encode/decode, intent parsing, currency formatting of whole lists.
 * - [io]: blocking I/O: Room, DataStore, files and network sockets.
 */
interface AppDispatchers {
    val main: CoroutineDispatcher
    val default: CoroutineDispatcher
    val io: CoroutineDispatcher
}

object DefaultAppDispatchers : AppDispatchers {
    override val main: CoroutineDispatcher get() = Dispatchers.Main.immediate
    override val default: CoroutineDispatcher get() = Dispatchers.Default
    override val io: CoroutineDispatcher get() = Dispatchers.IO
}
