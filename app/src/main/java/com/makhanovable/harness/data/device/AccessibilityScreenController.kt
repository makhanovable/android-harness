package com.makhanovable.harness.data.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.makhanovable.harness.domain.device.ScreenController
import com.makhanovable.harness.domain.model.AgentAction
import com.makhanovable.harness.domain.model.ScreenElement
import com.makhanovable.harness.domain.model.ScreenSnapshot
import com.makhanovable.harness.service.AgentAccessibilityService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

@Singleton
class AccessibilityScreenController @Inject constructor(
    @ApplicationContext private val context: Context,
) : ScreenController {

    /** Nodes of the last snapshot, addressed by the ids given to the model. */
    @Volatile
    private var nodes: Map<Int, AccessibilityNodeInfo> = emptyMap()

    private val service: AgentAccessibilityService? get() = AgentAccessibilityService.instance

    override val isAvailable: Boolean get() = service != null

    override suspend fun snapshot(): ScreenSnapshot = withContext(Dispatchers.Default) {
        val root = service?.rootInActiveWindow
            ?: return@withContext ScreenSnapshot(null, emptyList(), "(экран недоступен)").also { nodes = emptyMap() }

        val found = LinkedHashMap<Int, AccessibilityNodeInfo>()
        val elements = mutableListOf<ScreenElement>()
        val text = StringBuilder()
        collect(root, found, elements, text)
        nodes = found
        ScreenSnapshot(
            packageName = root.packageName?.toString(),
            elements = elements,
            description = text.toString().ifBlank { "(на экране нет доступных элементов)" },
        )
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        found: MutableMap<Int, AccessibilityNodeInfo>,
        elements: MutableList<ScreenElement>,
        out: StringBuilder,
    ) {
        if (found.size >= MAX_ELEMENTS) return
        if (node.isVisibleToUser) {
            val label = node.label()
            val interactive = node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
            if (label.isNotEmpty() || interactive) {
                val id = found.size + 1
                found[id] = node
                elements += ScreenElement(id, label, node.isClickable, node.isEditable, node.isFocused)
                out.append('[').append(id).append("] ")
                    .append(node.className?.toString()?.substringAfterLast('.') ?: "View")
                if (label.isNotEmpty()) out.append(" \"").append(label).append('"')
                if (node.isClickable) out.append(" clickable")
                if (node.isEditable) out.append(" editable")
                if (node.isScrollable) out.append(" scrollable")
                if (node.isCheckable) out.append(if (node.isChecked) " checked" else " unchecked")
                if (!node.isEnabled) out.append(" disabled")
                out.append('\n')
            }
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collect(it, found, elements, out) }
        }
    }

    private fun AccessibilityNodeInfo.label(): String {
        val raw = text?.toString()?.takeIf { it.isNotBlank() }
            ?: contentDescription?.toString()?.takeIf { it.isNotBlank() }
            ?: hintText?.toString()
            ?: ""
        return raw.replace('\n', ' ').trim().take(MAX_LABEL)
    }

    override suspend fun perform(action: AgentAction): String {
        val service = service ?: return "Ошибка: служба специальных возможностей выключена"
        val outcome = when (action) {
            is AgentAction.OpenApp -> openApp(action.appName)
            is AgentAction.Tap -> tap(service, action.nodeId)
            // The agent loop resolves the text to an element before it gets here.
            is AgentAction.TapText -> return "Ошибка: элемент «${action.text}» не найден"
            is AgentAction.TypeText -> typeText(action.nodeId, action.text)
            is AgentAction.Scroll -> scroll(action.nodeId, action.forward)
            AgentAction.Back -> global(service, AccessibilityService.GLOBAL_ACTION_BACK)
            AgentAction.Home -> global(service, AccessibilityService.GLOBAL_ACTION_HOME)
            is AgentAction.Wait -> {
                delay(action.millis)
                return "ok"
            }
            is AgentAction.AskConfirmation, is AgentAction.Finish -> return "ok"
        }
        delay(SETTLE_DELAY_MS) // let the UI react before the next snapshot
        return outcome
    }

    private fun global(service: AccessibilityService, action: Int) =
        if (service.performGlobalAction(action)) "ok" else "Ошибка: действие не выполнено"

    private suspend fun tap(service: AccessibilityService, id: Int): String {
        val node = nodes[id] ?: return unknownId(id)
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return "ok"

        // Some apps (custom views, Compose, games) ignore ACTION_CLICK: fall back to a real touch.
        val bounds = Rect().also(node::getBoundsInScreen)
        if (bounds.isEmpty) return "Ошибка: элемент не на экране"
        return if (gestureTap(service, bounds.exactCenterX(), bounds.exactCenterY())) "ok"
        else "Ошибка: нажатие не выполнено"
    }

    private suspend fun gestureTap(service: AccessibilityService, x: Float, y: Float): Boolean =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
                .build()
            val dispatched = service.dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(description: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(description: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null,
            )
            if (!dispatched && cont.isActive) cont.resume(false)
        }

    private fun typeText(id: Int, text: String): String {
        val node = nodes[id] ?: return unknownId(id)
        if (!node.isEditable) return "Ошибка: элемент $id не является полем ввода"
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "ok"
        else "Ошибка: текст не введён"
    }

    private fun scroll(id: Int, forward: Boolean): String {
        var target: AccessibilityNodeInfo? = nodes[id] ?: return unknownId(id)
        while (target != null && !target.isScrollable) target = target.parent
        target ?: return "Ошибка: элемент $id не прокручивается"
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return if (target.performAction(action)) "ok" else "Дальше прокрутить нельзя"
    }

    private fun openApp(name: String): String {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }

        val wanted = name.normalized()
        val match = apps.firstOrNull { it.first.normalized() == wanted }
            ?: apps.firstOrNull { wanted in it.first.normalized() || it.first.normalized() in wanted }
            ?: apps.firstOrNull { wanted in it.second.lowercase() }
            ?: return "Приложение «$name» не найдено. Установлены: " +
                apps.map { it.first }.sorted().take(MAX_APPS_LISTED).joinToString(", ")

        val intent = pm.getLaunchIntentForPackage(match.second)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return "Ошибка: «${match.first}» нельзя запустить"
        // Started from the accessibility service: it is exempt from background-start limits.
        (service ?: context).startActivity(intent)
        return "Открыто «${match.first}»"
    }

    private fun String.normalized() = lowercase().filter { it.isLetterOrDigit() }

    private fun unknownId(id: Int) = "Ошибка: элемента $id нет на текущем экране"

    private companion object {
        const val MAX_ELEMENTS = 200
        const val MAX_LABEL = 80
        const val MAX_APPS_LISTED = 60
        const val SETTLE_DELAY_MS = 900L
    }
}
