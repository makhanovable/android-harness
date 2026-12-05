package com.makhanovable.harness.domain.usecase

import com.makhanovable.harness.di.ApplicationScope
import com.makhanovable.harness.domain.model.AgentResult
import com.makhanovable.harness.domain.model.AgentState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import javax.inject.Inject
import javax.inject.Singleton

/** Single entry point for running commands: one at a time, observable, cancellable. */
@Singleton
class AgentCoordinator @Inject constructor(
    private val runCommand: RunCommandUseCase,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<AgentState>(AgentState.Idle)
    val state: StateFlow<AgentState> = _state.asStateFlow()

    private val mutex = Mutex()
    @Volatile
    private var current: Deferred<AgentResult>? = null

    /** Runs [command] and waits for it. Returns null when another command is already running. */
    suspend fun execute(command: String): AgentResult? {
        if (!mutex.tryLock()) return null
        try {
            _state.value = AgentState.Running(command, "Думаю…")
            val job = scope.async {
                runCommand(command) { step -> _state.value = AgentState.Running(command, step) }
            }
            current = job
            return try {
                job.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive() // rethrow if the caller itself was cancelled
                AgentResult(false, "Остановлено")
            }
        } finally {
            current = null
            _state.value = AgentState.Idle
            mutex.unlock()
        }
    }

    fun submit(command: String) {
        scope.launch { execute(command) }
    }

    fun cancel() {
        current?.cancel()
    }
}
