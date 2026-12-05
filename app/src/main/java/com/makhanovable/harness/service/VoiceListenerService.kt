package com.makhanovable.harness.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.makhanovable.harness.R
import com.makhanovable.harness.domain.device.Speaker
import com.makhanovable.harness.domain.device.SpeechListener
import com.makhanovable.harness.domain.device.VoiceListeningController
import com.makhanovable.harness.domain.repository.SettingsRepository
import com.makhanovable.harness.domain.usecase.AgentCoordinator
import com.makhanovable.harness.presentation.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the microphone open in the background: waits for the wake word, takes the
 * command that follows it and hands it to the agent.
 */
@AndroidEntryPoint
class VoiceListenerService : Service() {

    @Inject lateinit var listener: SpeechListener
    @Inject lateinit var speaker: Speaker
    @Inject lateinit var coordinator: AgentCoordinator
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var controller: VoiceListeningControllerImpl

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            scope.launch {
                val wakeWord = settings.settings.first().wakeWord
                try {
                    startInForeground(wakeWord)
                } catch (e: Exception) {
                    // Microphone permission revoked, or started while the app is not visible.
                    stopSelf()
                    return@launch
                }
                controller.setListening(true)
                listenLoop()
            }
        }
        // Not sticky: a microphone service cannot be restarted from the background anyway.
        return START_NOT_STICKY
    }

    private suspend fun listenLoop() {
        while (scope.isActive) {
            val heard = listener.listenOnce()
            if (heard == null) {
                delay(RETRY_DELAY_MS)
                continue
            }
            val wakeWord = settings.settings.first().wakeWord
            val index = heard.lowercase().indexOf(wakeWord)
            if (index < 0) continue

            var command = heard.substring(index + wakeWord.length).trim(' ', ',', '.', '!')
            if (command.isEmpty()) {
                speaker.speak("Слушаю")
                command = listener.listenOnce()?.trim().orEmpty()
                if (command.isEmpty()) continue
            }

            val result = coordinator.execute(command)
            speaker.speak(result?.summary ?: "Я ещё выполняю предыдущую команду")
        }
    }

    private fun startInForeground(wakeWord: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, VoiceListenerService::class.java).setAction(ACTION_STOP), immutable,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text, wakeWord))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, getString(R.string.notification_stop), stop)
            .build()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        controller.setListening(false)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.makhanovable.harness.STOP_LISTENING"
        private const val CHANNEL_ID = "voice_agent"
        private const val NOTIFICATION_ID = 1
        private const val RETRY_DELAY_MS = 400L
    }
}

@Singleton
class VoiceListeningControllerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : VoiceListeningController {

    private val _isListening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    internal fun setListening(value: Boolean) {
        _isListening.value = value
    }

    override fun start() {
        ContextCompat.startForegroundService(context, Intent(context, VoiceListenerService::class.java))
    }

    override fun stop() {
        context.stopService(Intent(context, VoiceListenerService::class.java))
    }
}
