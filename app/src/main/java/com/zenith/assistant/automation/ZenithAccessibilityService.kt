package com.zenith.assistant.automation

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ZenithAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Event-driven updates can be extended in future routines without polling.
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun executeGlobalAction(action: GlobalActionType): AutomationActionResult {
        val code = when (action) {
            GlobalActionType.HOME -> GLOBAL_ACTION_HOME
            GlobalActionType.BACK -> GLOBAL_ACTION_BACK
            GlobalActionType.RECENTS -> GLOBAL_ACTION_RECENTS
            GlobalActionType.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            GlobalActionType.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
            GlobalActionType.LOCK_SCREEN -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    GLOBAL_ACTION_LOCK_SCREEN
                } else {
                    return AutomationActionResult(
                        success = false,
                        message = "Lock Screen action requires Android 9 (API 28) or higher."
                    )
                }
            }
        }
        val ok = performGlobalAction(code)
        return if (ok) {
            AutomationActionResult(success = true, message = "Executed global action: ${action.label}.")
        } else {
            AutomationActionResult(success = false, message = "Android rejected global action: ${action.label}.")
        }
    }

    fun readVisibleScreenText(maxElements: Int = 40): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val lines = mutableListOf<String>()
        collectText(root, lines, maxElements)
        return lines.distinct()
    }

    fun clickElementByText(query: String): AutomationActionResult {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(success = false, message = "No active window available to inspect.")
        val cleaned = query.trim()
        if (cleaned.isEmpty()) {
            return AutomationActionResult(success = false, message = "Target element text cannot be empty.")
        }

        val targetNode = findNodeByTextOrDesc(root, cleaned)
            ?: return AutomationActionResult(
                success = false,
                message = "Could not find any visible UI element matching \"$cleaned\"."
            )

        var clickable: AccessibilityNodeInfo? = targetNode
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }

        val clicked = clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        return if (clicked) {
            AutomationActionResult(success = true, message = "Clicked accessible UI element matching \"$cleaned\".")
        } else {
            AutomationActionResult(
                success = false,
                message = "Found element \"$cleaned\" but Android reported it is not clickable."
            )
        }
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>, limit: Int) {
        if (node == null || out.size >= limit) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = text.ifEmpty { desc }
        if (label.isNotEmpty()) {
            out.add(label.take(120))
        }
        for (i in 0 until node.childCount) {
            if (out.size >= limit) break
            collectText(node.getChild(i), out, limit)
        }
    }

    private fun findNodeByTextOrDesc(node: AccessibilityNodeInfo?, query: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (text.contains(query, ignoreCase = true) || desc.contains(query, ignoreCase = true)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findNodeByTextOrDesc(node.getChild(i), query)
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile
        var instance: ZenithAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
