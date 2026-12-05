package com.makhanovable.harness.domain.device

import com.makhanovable.harness.domain.model.AgentAction
import com.makhanovable.harness.domain.model.AgentResult
import com.makhanovable.harness.domain.model.PermissionStatus
import com.makhanovable.harness.domain.model.ScreenSnapshot
import kotlinx.coroutines.flow.StateFlow

/** Reads the screen and performs UI actions on the device. */
interface ScreenController {
    val isAvailable: Boolean
    suspend fun snapshot(): ScreenSnapshot

    /** Performs [action] and returns a short description of the outcome for the model. */
    suspend fun perform(action: AgentAction): String
}

interface SpeechListener {
    /** Listens for one utterance; null when nothing was recognised. */
    suspend fun listenOnce(): String?
}

interface Speaker {
    suspend fun speak(text: String)
}

interface UserConfirmer {
    suspend fun confirm(question: String): Boolean
}

interface PermissionChecker {
    fun status(): PermissionStatus
}

/** Starts and stops background wake-word listening. */
interface VoiceListeningController {
    val isListening: StateFlow<Boolean>
    fun start()
    fun stop()
}

/** Receives every step of a running command, for logs and progress notifications. */
interface AgentTracer {
    fun commandStarted(command: String)
    fun decision(step: Int, thought: String?, action: String)
    fun outcome(step: Int, outcome: String)
    fun commandFinished(command: String, result: AgentResult)
}
