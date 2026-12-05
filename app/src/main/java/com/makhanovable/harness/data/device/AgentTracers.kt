package com.makhanovable.harness.data.device

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.makhanovable.harness.R
import com.makhanovable.harness.domain.device.AgentTracer
import com.makhanovable.harness.domain.model.AgentResult
import com.makhanovable.harness.presentation.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Step-by-step trace in Logcat, tag [TAG]. */
@Singleton
class LogcatAgentTracer @Inject constructor() : AgentTracer {

    override fun commandStarted(command: String) {
        Log.i(TAG, "=== КОМАНДА: $command")
    }

    override fun decision(step: Int, thought: String?, action: String) {
        Log.i(TAG, "[$step] мысль: ${thought ?: "—"}")
        Log.i(TAG, "[$step] действие: $action")
    }

    override fun outcome(step: Int, outcome: String) {
        Log.i(TAG, "[$step] результат: $outcome")
    }

    override fun commandFinished(command: String, result: AgentResult) {
        Log.i(TAG, "=== ${if (result.success) "ГОТОВО" else "НЕ ВЫПОЛНЕНО"}: ${result.summary}")
    }

    private companion object {
        const val TAG = "HarnessAgent"
    }
}

/**
 * One notification per command, updated on every step. It is silent and never pops up
 * over the screen: a heads-up banner would cover the buttons the agent is about to tap.
 */
@Singleton
class NotificationAgentTracer @Inject constructor(
    @ApplicationContext private val context: Context,
) : AgentTracer {

    private val manager = context.getSystemService(NotificationManager::class.java)
    private val lines = ArrayDeque<String>()
    private var command = ""

    @Synchronized
    override fun commandStarted(command: String) {
        this.command = command
        lines.clear()
        show(status = "Думаю…", ongoing = true)
    }

    @Synchronized
    override fun decision(step: Int, thought: String?, action: String) {
        thought?.let { add("$step. 💭 $it") }
        add("$step. → $action")
        show(status = action, ongoing = true)
    }

    @Synchronized
    override fun outcome(step: Int, outcome: String) {
        if (outcome != "ok") add("    $outcome")
        show(status = lines.lastOrNull().orEmpty(), ongoing = true)
    }

    @Synchronized
    override fun commandFinished(command: String, result: AgentResult) {
        add((if (result.success) "✓ " else "✗ ") + result.summary)
        show(status = result.summary, ongoing = false)
    }

    private fun add(line: String) {
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    private fun show(status: String, ongoing: Boolean) {
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.progress_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(command)
            .setContentText(status)
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n").ifEmpty { status }))
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setAutoCancel(!ongoing)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private companion object {
        const val CHANNEL_ID = "agent_progress"
        const val NOTIFICATION_ID = 2
        const val MAX_LINES = 12
    }
}

@Singleton
class CompositeAgentTracer @Inject constructor(
    logcat: LogcatAgentTracer,
    notifications: NotificationAgentTracer,
) : AgentTracer {

    private val tracers = listOf(logcat, notifications)

    override fun commandStarted(command: String) = each { it.commandStarted(command) }
    override fun decision(step: Int, thought: String?, action: String) = each { it.decision(step, thought, action) }
    override fun outcome(step: Int, outcome: String) = each { it.outcome(step, outcome) }
    override fun commandFinished(command: String, result: AgentResult) = each { it.commandFinished(command, result) }

    /** Tracing must never break the command itself. */
    private inline fun each(block: (AgentTracer) -> Unit) {
        tracers.forEach { runCatching { block(it) } }
    }
}
