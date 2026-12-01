package io.github.manihq.expenseagent.ui

import io.github.manihq.expenseagent.data.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `starts from the current settings`() {
        val vm = MainViewModel(MutableStateFlow(AppSettings(requireUnlock = false, dynamicColor = true)))
        assertEquals(MainUiState(requireUnlock = false, dynamicColor = true), vm.state.value)
    }

    @Test
    fun `only emits when the shell settings change`() = runTest(dispatcher) {
        val settings = MutableStateFlow(AppSettings())
        val vm = MainViewModel(settings)
        val emitted = mutableListOf<MainUiState>()
        backgroundScope.launch { vm.state.collect { emitted += it } }

        settings.value = settings.value.copy(apiKey = "sk-test", currency = "EUR", model = "other")
        settings.value = settings.value.copy(dynamicColor = true)
        settings.value = settings.value.copy(requireUnlock = false)

        assertEquals(
            listOf(
                MainUiState(requireUnlock = true, dynamicColor = false),
                MainUiState(requireUnlock = true, dynamicColor = true),
                MainUiState(requireUnlock = false, dynamicColor = true),
            ),
            emitted,
        )
    }
}
