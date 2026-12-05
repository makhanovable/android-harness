package com.makhanovable.harness.presentation.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.makhanovable.harness.domain.device.PermissionChecker
import com.makhanovable.harness.domain.device.VoiceListeningController
import com.makhanovable.harness.domain.model.AgentState
import com.makhanovable.harness.domain.model.AppSettings
import com.makhanovable.harness.domain.model.CommandRecord
import com.makhanovable.harness.domain.model.PermissionStatus
import com.makhanovable.harness.domain.repository.CommandRepository
import com.makhanovable.harness.domain.repository.SettingsRepository
import com.makhanovable.harness.domain.usecase.AgentCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MainUiState(
    val commands: List<CommandRecord> = emptyList(),
    val agentState: AgentState = AgentState.Idle,
    val isListening: Boolean = false,
    val wakeWord: String = AppSettings.DEFAULT_WAKE_WORD,
    val permissions: PermissionStatus = PermissionStatus(true, true, true),
    val llmConfigured: Boolean = true,
)

@HiltViewModel
class MainViewModel @Inject constructor(
    private val commandRepository: CommandRepository,
    private val coordinator: AgentCoordinator,
    private val listening: VoiceListeningController,
    private val permissionChecker: PermissionChecker,
    settings: SettingsRepository,
) : ViewModel() {

    private val permissions = MutableStateFlow(permissionChecker.status())

    val state: StateFlow<MainUiState> = combine(
        commandRepository.observeRecent(),
        coordinator.state,
        listening.isListening,
        settings.settings,
        permissions,
    ) { commands, agentState, isListening, appSettings, permissionStatus ->
        MainUiState(commands, agentState, isListening, appSettings.wakeWord, permissionStatus, appSettings.llm.isConfigured)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MainUiState(permissions = permissions.value))

    fun refreshPermissions() {
        permissions.value = permissionChecker.status()
    }

    fun setListening(enabled: Boolean) {
        if (enabled) listening.start() else listening.stop()
    }

    fun submit(command: String) {
        val text = command.trim()
        if (text.isNotEmpty()) coordinator.submit(text)
    }

    fun cancel() = coordinator.cancel()

    fun clearHistory() {
        viewModelScope.launch { commandRepository.clear() }
    }
}
