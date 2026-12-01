package io.github.manihq.expenseagent.data.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class AppSettings(
    val apiKey: String = "",
    val baseUrl: String = DEFAULT_BASE_URL,
    val model: String = DEFAULT_MODEL,
    val currency: String = "USD",
    val requireUnlock: Boolean = true,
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
 */
class SettingsRepository(context: Context, scope: CoroutineScope) {
    private val store = context.applicationContext.dataStore

    val settings: StateFlow<AppSettings> = store.data
        .map { it.toSettings() }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs ->
            val next = transform(prefs.toSettings())
            prefs[API_KEY] = next.apiKey.trim()
            prefs[BASE_URL] = next.baseUrl.trim().trimEnd('/')
            prefs[MODEL] = next.model.trim()
            prefs[CURRENCY] = next.currency.trim().uppercase().take(3)
            prefs[REQUIRE_UNLOCK] = next.requireUnlock
        }
    }

    private fun Preferences.toSettings() = AppSettings(
        apiKey = this[API_KEY].orEmpty(),
        baseUrl = this[BASE_URL] ?: AppSettings.DEFAULT_BASE_URL,
        model = this[MODEL] ?: AppSettings.DEFAULT_MODEL,
        currency = this[CURRENCY] ?: "USD",
        requireUnlock = this[REQUIRE_UNLOCK] ?: true,
    )

    private companion object {
        val API_KEY = stringPreferencesKey("api_key")
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL = stringPreferencesKey("model")
        val CURRENCY = stringPreferencesKey("currency")
        val REQUIRE_UNLOCK = booleanPreferencesKey("require_unlock")
    }
}
