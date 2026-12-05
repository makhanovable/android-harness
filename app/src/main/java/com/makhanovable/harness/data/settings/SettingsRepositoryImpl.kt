package com.makhanovable.harness.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.makhanovable.harness.BuildConfig
import com.makhanovable.harness.domain.model.AppSettings
import com.makhanovable.harness.domain.model.LlmProvider
import com.makhanovable.harness.domain.model.LlmSettings
import com.makhanovable.harness.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val crypto: CryptoManager,
) : SettingsRepository {

    override val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        AppSettings(
            llm = readLlm(prefs),
            wakeWord = prefs[WAKE_WORD] ?: AppSettings.DEFAULT_WAKE_WORD,
            onboardingCompleted = prefs[ONBOARDING_DONE] ?: false,
        )
    }.distinctUntilChanged()

    override fun defaults(provider: LlmProvider): LlmSettings {
        val defaults = LlmSettings.defaults(provider)
        return if (provider == LlmProvider.CLAUDE) defaults.copy(apiKey = BuildConfig.DEFAULT_CLAUDE_API_KEY) else defaults
    }

    private fun readLlm(prefs: Preferences): LlmSettings {
        // Settings saved before providers existed have no provider: start over from the defaults.
        val provider = prefs[PROVIDER]?.let { name -> LlmProvider.entries.firstOrNull { it.name == name } }
            ?: return defaults(LlmProvider.CLAUDE)
        val defaults = defaults(provider)
        return LlmSettings(
            provider = provider,
            apiKey = prefs[API_KEY]?.let(crypto::decrypt).orEmpty(),
            baseUrl = prefs[BASE_URL] ?: defaults.baseUrl,
            model = prefs[MODEL] ?: defaults.model,
        )
    }

    override suspend fun updateLlm(llm: LlmSettings) {
        dataStore.edit { prefs ->
            prefs[PROVIDER] = llm.provider.name
            prefs[API_KEY] = crypto.encrypt(llm.apiKey.trim())
            prefs[BASE_URL] = llm.baseUrl.trim().trimEnd('/')
            prefs[MODEL] = llm.model.trim()
        }
    }

    override suspend fun setWakeWord(wakeWord: String) {
        dataStore.edit { it[WAKE_WORD] = wakeWord.trim().lowercase() }
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        dataStore.edit { it[ONBOARDING_DONE] = completed }
    }

    private companion object {
        val PROVIDER = stringPreferencesKey("provider")
        val API_KEY = stringPreferencesKey("api_key_encrypted")
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL = stringPreferencesKey("model")
        val WAKE_WORD = stringPreferencesKey("wake_word")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
    }
}
