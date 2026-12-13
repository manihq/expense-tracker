package io.github.manihq.expenseagent.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.manihq.expenseagent.core.AppDispatchers
import java.io.File
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {

    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.IO
        override val io: CoroutineDispatcher = Dispatchers.IO
    }
    private val file by lazy { File(folder.root, "settings.preferences_pb") }
    private val store by lazy { PreferenceDataStoreFactory.create(scope = scope) { file } }
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** Counts encryptions; [broken] makes every call fail like a lost Keystore key. */
    private inner class CountingCipher : SecretCipher {
        private val real = AesGcmSecretCipher { key }
        var encryptions = 0
        var broken = false
        override fun encrypt(plaintext: String): String {
            if (broken) throw GeneralSecurityException("keystore unavailable")
            encryptions++
            return real.encrypt(plaintext)
        }
        override fun decrypt(ciphertext: String): String {
            if (broken) throw GeneralSecurityException("key invalidated")
            return real.decrypt(ciphertext)
        }
    }

    private val cipher = CountingCipher()
    private val apiKey = "sk-proj-abc123DEF456ghi789"

    private fun repository() = SettingsRepository(store, scope, dispatchers, cipher)

    private suspend fun SettingsRepository.awaitSettings(predicate: (AppSettings) -> Boolean) =
        withTimeout(5_000) { settings.first(predicate) }

    private suspend fun stored(name: String): String? = store.data.first()[stringPreferencesKey(name)]

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `the API key is stored encrypted, never in plain text`() = runBlocking {
        val repo = repository()
        repo.update { it.copy(apiKey = "  $apiKey  ", model = "gpt-4o") }

        val settings = repo.awaitSettings { it.apiKey.isNotEmpty() }
        assertEquals(apiKey, settings.apiKey)
        assertEquals("gpt-4o", settings.model)
        assertNull(stored("api_key"))
        assertTrue(stored("api_key_encrypted")!!.isNotBlank())
        assertFalse("the file on disk never contains the key", String(file.readBytes(), Charsets.ISO_8859_1).contains(apiKey))
    }

    @Test
    fun `a plain-text key from an older version is encrypted on start`() = runBlocking {
        store.edit { it[stringPreferencesKey("api_key")] = apiKey }

        val repo = repository()
        repo.awaitSettings { it.apiKey == apiKey }
        withTimeout(5_000) { while (stored("api_key") != null) kotlinx.coroutines.delay(20) }

        assertTrue(stored("api_key_encrypted")!!.isNotBlank())
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains(apiKey))
    }

    @Test
    fun `changing other settings does not re-encrypt an unchanged key`() = runBlocking {
        val repo = repository()
        repo.update { it.copy(apiKey = apiKey) }
        val sealed = stored("api_key_encrypted")

        repo.update { it.copy(currency = "eur", requireUnlock = false) }
        repo.awaitSettings { it.currency == "EUR" }

        assertEquals(1, cipher.encryptions)
        assertEquals(sealed, stored("api_key_encrypted"))
        assertEquals(apiKey, repo.settings.value.apiKey)
    }

    @Test
    fun `clearing the key removes the encrypted value`() = runBlocking {
        val repo = repository()
        repo.update { it.copy(apiKey = apiKey) }
        repo.update { it.copy(apiKey = "") }

        repo.awaitSettings { it.apiKey.isEmpty() && !it.modelConfigured }
        assertNull(stored("api_key_encrypted"))
    }

    @Test
    fun `a key that can't be decrypted reads as not configured instead of crashing`() = runBlocking {
        val repo = repository()
        repo.update { it.copy(apiKey = apiKey, currency = "INR") }
        repo.awaitSettings { it.apiKey == apiKey }

        cipher.broken = true
        store.edit { it[stringPreferencesKey("model")] = "other-model" } // forces a re-read

        val settings = repo.awaitSettings { it.model == "other-model" }
        assertEquals("", settings.apiKey)
        assertEquals("INR", settings.currency)
        assertFalse(settings.modelConfigured)
    }

    @Test
    fun `if the Keystore is unavailable the old plain key keeps working until the next start`() = runBlocking {
        store.edit { it[stringPreferencesKey("api_key")] = apiKey }
        cipher.broken = true

        val repo = repository()
        assertEquals(apiKey, repo.awaitSettings { it.apiKey.isNotEmpty() }.apiKey)
        assertNull(stored("api_key_encrypted"))
    }
}
