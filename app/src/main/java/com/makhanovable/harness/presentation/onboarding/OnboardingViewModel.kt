package com.makhanovable.harness.presentation.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.makhanovable.harness.domain.device.PermissionChecker
import com.makhanovable.harness.domain.model.AppSettings
import com.makhanovable.harness.domain.model.LlmProvider
import com.makhanovable.harness.domain.model.LlmSettings
import com.makhanovable.harness.domain.model.PermissionStatus
import com.makhanovable.harness.domain.repository.AgentBrain
import com.makhanovable.harness.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface KeyCheck {
    data object Idle : KeyCheck
    data object Checking : KeyCheck
    data object Ok : KeyCheck
    data class Error(val message: String) : KeyCheck
}

data class OnboardingUiState(
    val provider: LlmProvider = LlmProvider.CLAUDE,
    val apiKey: String = "",
    val baseUrl: String = "",
    val model: String = LlmSettings.CLAUDE_DEFAULT_MODEL,
    val wakeWord: String = AppSettings.DEFAULT_WAKE_WORD,
    val keyCheck: KeyCheck = KeyCheck.Idle,
    val permissions: PermissionStatus = PermissionStatus(false, false, false),
) {
    val canFinish: Boolean get() = keyCheck == KeyCheck.Ok && permissions.allRequired && wakeWord.isNotBlank()
}

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val brain: AgentBrain,
    private val permissionChecker: PermissionChecker,
) : ViewModel() {

    private val _state = MutableStateFlow(OnboardingUiState(permissions = permissionChecker.status()))
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = settings.settings.first()
            _state.update {
                it.copy(
                    provider = saved.llm.provider,
                    apiKey = saved.llm.apiKey,
                    baseUrl = saved.llm.baseUrl,
                    model = saved.llm.model,
                    wakeWord = saved.wakeWord,
                    // A key saved earlier was already verified.
                    keyCheck = if (saved.llm.isConfigured) KeyCheck.Ok else KeyCheck.Idle,
                )
            }
        }
    }

    /** Switching provider starts from that provider's defaults: one provider's key never carries over to another. */
    fun onProviderChange(provider: LlmProvider) = _state.update {
        if (it.provider == provider) return@update it
        val defaults = settings.defaults(provider)
        it.copy(
            provider = provider,
            apiKey = defaults.apiKey,
            baseUrl = defaults.baseUrl,
            model = defaults.model,
            keyCheck = KeyCheck.Idle,
        )
    }

    fun onApiKeyChange(value: String) = _state.update { it.copy(apiKey = value, keyCheck = KeyCheck.Idle) }
    fun onBaseUrlChange(value: String) = _state.update { it.copy(baseUrl = value, keyCheck = KeyCheck.Idle) }
    fun onModelChange(value: String) = _state.update { it.copy(model = value, keyCheck = KeyCheck.Idle) }
    fun onWakeWordChange(value: String) = _state.update { it.copy(wakeWord = value) }

    fun refreshPermissions() = _state.update { it.copy(permissions = permissionChecker.status()) }

    fun verifyAndSave() {
        val current = _state.value
        if (current.keyCheck == KeyCheck.Checking) return
        val llm = LlmSettings(
            provider = current.provider,
            apiKey = current.apiKey.trim(),
            baseUrl = current.baseUrl.trim().trimEnd('/'),
            model = current.model.trim(),
        )
        val needsUrl = llm.provider == LlmProvider.OPENAI_COMPATIBLE
        if (llm.apiKey.isEmpty() || llm.model.isEmpty() || (needsUrl && llm.baseUrl.isEmpty())) {
            _state.update { it.copy(keyCheck = KeyCheck.Error("Заполните все поля")) }
            return
        }
        _state.update { it.copy(keyCheck = KeyCheck.Checking) }
        viewModelScope.launch {
            val result = try {
                brain.validate(llm)
                settings.updateLlm(llm)
                KeyCheck.Ok
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("HarnessLLM", "Проверка ключа не прошла", e)
                KeyCheck.Error(e.message ?: "Не удалось проверить ключ: ${e.javaClass.simpleName}")
            }
            _state.update { it.copy(keyCheck = result) }
        }
    }

    fun finish(onDone: () -> Unit) {
        viewModelScope.launch {
            settings.setWakeWord(_state.value.wakeWord)
            settings.setOnboardingCompleted(true)
            onDone()
        }
    }
}
