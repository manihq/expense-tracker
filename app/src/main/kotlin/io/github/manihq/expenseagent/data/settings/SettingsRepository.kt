package io.github.manihq.expenseagent.data.settings

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.manihq.expenseagent.core.AppDispatchers
import io.github.manihq.expenseagent.core.DefaultAppDispatchers
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppSettings(
    val apiKey: String = "",
    val baseUrl: String = DEFAULT_BASE_URL,
    val model: String = DEFAULT_MODEL,
    val currency: String = "USD",
    val requireUnlock: Boolean = true,
    /** Material You: derive the colour scheme from the wallpaper on Android 12+. */
    val dynamicColor: Boolean = false,
) {
    val modelConfigured: Boolean get() = apiKey.isNotBlank() && baseUrl.isNotBlank() && model.isNotBlank()

    companion object {
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_MODEL = "gpt-4o-mini"
    }
}

private val Context.dataStore by preferencesDataStore(name = "settings")

/**
 * App preferences. The API key never leaves the device except in requests to the
 * configured provider, and the app itself sits behind the biometric lock.
 *
 * The API key can spend the user's money, so it is stored encrypted ([cipher], backed by an
 * Android Keystore key) instead of in plain text like the other preferences. A key saved in
 * plain text by an older version is encrypted on start.
 */
class SettingsRepository(
    private val store: DataStore<Preferences>,
    scope: CoroutineScope,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
    private val cipher: SecretCipher = AndroidKeystoreKey.cipher(),
) {
    constructor(context: Context, scope: CoroutineScope, dispatchers: AppDispatchers = DefaultAppDispatchers) :
        this(context.applicationContext.dataStore, scope, dispatchers)

    init {
        scope.launch(dispatchers.io) { migratePlainTextKey() }
    }

    /** File reads and decryption happen on IO; the shared value is cached so readers never block. */
    val settings: StateFlow<AppSettings> = store.data
        .map { it.toSettings() }
        .distinctUntilChanged()
        .flowOn(dispatchers.io)
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    suspend fun update(transform: (AppSettings) -> AppSettings) = withContext(dispatchers.io) {
        store.edit { prefs ->
            val current = prefs.toSettings()
            val next = transform(current)
            val apiKey = next.apiKey.trim()
            when {
                apiKey.isEmpty() -> prefs.remove(API_KEY_ENCRYPTED)
                // Unchanged: keep the stored ciphertext rather than re-encrypting on every settings change.
                apiKey == current.apiKey && prefs[API_KEY_ENCRYPTED] != null -> Unit
                else -> prefs[API_KEY_ENCRYPTED] = cipher.encrypt(apiKey)
            }
            prefs.remove(API_KEY_PLAIN)
            prefs[BASE_URL] = next.baseUrl.trim().trimEnd('/')
            prefs[MODEL] = next.model.trim()
            prefs[CURRENCY] = next.currency.trim().uppercase().take(3)
            prefs[REQUIRE_UNLOCK] = next.requireUnlock
            prefs[DYNAMIC_COLOR] = next.dynamicColor
        }
        Unit
    }

    /** Encrypts a key that an older version stored in plain text, and deletes the plain copy. */
    private suspend fun migratePlainTextKey() {
        try {
            store.edit { prefs ->
                val plain = prefs[API_KEY_PLAIN] ?: return@edit
                if (plain.isNotBlank() && prefs[API_KEY_ENCRYPTED] == null) prefs[API_KEY_ENCRYPTED] = cipher.encrypt(plain.trim())
                prefs.remove(API_KEY_PLAIN)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keystore unavailable: keep the plain value for now and try again on the next start.
            Log.w(TAG, "Could not encrypt the stored API key", e)
        }
    }

    private fun Preferences.apiKey(): String {
        val encrypted = this[API_KEY_ENCRYPTED]
        if (encrypted != null) {
            return try {
                cipher.decrypt(encrypted)
            } catch (e: Exception) {
                // Keystore key lost (e.g. data restored to another device) or value tampered with:
                // treat as not configured so the user re-enters it, rather than crashing.
                Log.w(TAG, "Stored API key can't be decrypted", e)
                ""
            }
        }
        return this[API_KEY_PLAIN].orEmpty()
    }

    private fun Preferences.toSettings() = AppSettings(
        apiKey = apiKey(),
        baseUrl = this[BASE_URL] ?: AppSettings.DEFAULT_BASE_URL,
        model = this[MODEL] ?: AppSettings.DEFAULT_MODEL,
        currency = this[CURRENCY] ?: "USD",
        requireUnlock = this[REQUIRE_UNLOCK] ?: true,
        dynamicColor = this[DYNAMIC_COLOR] ?: false,
    )

    private companion object {
        const val TAG = "SettingsRepository"

        /** Written in plain text by versions before encryption; only read to migrate it. */
        val API_KEY_PLAIN = stringPreferencesKey("api_key")
        val API_KEY_ENCRYPTED = stringPreferencesKey("api_key_encrypted")
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL = stringPreferencesKey("model")
        val CURRENCY = stringPreferencesKey("currency")
        val REQUIRE_UNLOCK = booleanPreferencesKey("require_unlock")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
    }
}
