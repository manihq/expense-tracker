package io.github.manihq.expenseagent.ui

import io.github.manihq.expenseagent.agent.ChatMessage
import io.github.manihq.expenseagent.agent.Role
import io.github.manihq.expenseagent.data.settings.AppSettings
import io.github.manihq.expenseagent.data.settings.SettingsRepository
import io.github.manihq.expenseagent.fakes.InMemoryConversationStore
import io.github.manihq.expenseagent.ui.settings.SettingsEvent
import io.github.manihq.expenseagent.ui.settings.SettingsViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val stored = MutableStateFlow(AppSettings())
    private var updateGate: CompletableDeferred<Unit>? = null
    private val repository = mockk<SettingsRepository> {
        every { settings } returns stored
        coEvery { update(any()) } coAnswers {
            updateGate?.await()
            val transform = firstArg<(AppSettings) -> AppSettings>()
            stored.value = transform(stored.value)
            Unit
        }
    }
    private val conversation = InMemoryConversationStore(listOf(ChatMessage("m1", Role.USER, "hi", 1)))

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = SettingsViewModel(repository, conversation)

    @Test
    fun `the form mirrors saved settings until edited`() = runTest(dispatcher) {
        val vm = viewModel()
        backgroundScope.launch { vm.state.collect {} }

        assertEquals(stored.value, vm.state.value.draft)
        assertFalse(vm.state.value.hasChanges)
        assertFalse(vm.state.value.canSave)

        vm.onApiKeyChange("sk-test")
        vm.onBaseUrlChange("https://example.test/v1")
        vm.onModelChange("small-model")

        val edited = vm.state.value
        assertTrue(edited.hasChanges)
        assertTrue(edited.canSave)
        assertEquals("sk-test", edited.draft.apiKey)
        assertEquals("https://example.test/v1", edited.draft.baseUrl)
        assertEquals("small-model", edited.draft.model)
        assertEquals("", edited.saved.apiKey)

        vm.discardChanges()
        assertFalse(vm.state.value.hasChanges)
        assertEquals(stored.value, vm.state.value.draft)
    }

    @Test
    fun `currency input is normalised and validated`() = runTest(dispatcher) {
        val vm = viewModel()
        backgroundScope.launch { vm.state.collect {} }

        vm.onCurrencyChange("in r1x")
        assertEquals("INR", vm.state.value.draft.currency)
        assertTrue(vm.state.value.canSave)

        vm.onCurrencyChange("qqq")
        assertEquals("QQQ", vm.state.value.draft.currency)
        assertFalse("three letters that are not an ISO code", vm.state.value.currencyValid)

        vm.onCurrencyChange("e1")
        assertEquals("E", vm.state.value.draft.currency)
        assertFalse(vm.state.value.currencyValid)
        assertFalse(vm.state.value.canSave)

        vm.save()
        coVerify(exactly = 0) { repository.update(any()) }
    }

    @Test
    fun `save writes only the text fields, shows progress and reports success`() = runTest(dispatcher) {
        val vm = viewModel()
        backgroundScope.launch { vm.state.collect {} }
        updateGate = CompletableDeferred()

        vm.onApiKeyChange("sk-test")
        vm.onCurrencyChange("eur")
        vm.save()

        assertTrue(vm.state.value.saving)
        assertFalse(vm.state.value.canSave)
        vm.save() // ignored while saving
        coVerify(exactly = 1) { repository.update(any()) }

        // A toggle flipped meanwhile must not be overwritten by the older draft.
        stored.value = stored.value.copy(requireUnlock = false)
        updateGate!!.complete(Unit)

        assertFalse(vm.state.value.saving)
        assertFalse(vm.state.value.hasChanges)
        assertEquals("sk-test", stored.value.apiKey)
        assertEquals("EUR", stored.value.currency)
        assertFalse(stored.value.requireUnlock)
        assertEquals(SettingsEvent.Saved, vm.events.first())
    }

    @Test
    fun `toggles are saved immediately`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.setRequireUnlock(false)
        vm.setDynamicColor(true)

        assertFalse(stored.value.requireUnlock)
        assertTrue(stored.value.dynamicColor)
    }

    @Test
    fun `clearing the conversation empties the store and says so`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.clearConversation()

        assertTrue(conversation.messages.value.isEmpty())
        assertEquals(SettingsEvent.ConversationCleared, vm.events.first())
    }

    @Test
    fun `model is configured only with a key, url and model`() {
        assertFalse(AppSettings().modelConfigured)
        assertTrue(AppSettings(apiKey = "sk-test").modelConfigured)
        assertFalse(AppSettings(apiKey = "sk-test", baseUrl = " ").modelConfigured)
        assertFalse(AppSettings(apiKey = "sk-test", model = "").modelConfigured)
    }
}
