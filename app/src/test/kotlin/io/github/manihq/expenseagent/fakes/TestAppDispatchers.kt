package io.github.manihq.expenseagent.fakes

import io.github.manihq.expenseagent.core.AppDispatchers
import kotlinx.coroutines.CoroutineDispatcher

/** Routes Main, Default and IO through one test dispatcher, so tests stay deterministic. */
class TestAppDispatchers(dispatcher: CoroutineDispatcher) : AppDispatchers {
    override val main = dispatcher
    override val default = dispatcher
    override val io = dispatcher
}
