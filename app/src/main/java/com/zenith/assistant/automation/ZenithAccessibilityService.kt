package com.zenith.assistant.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class ZenithAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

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
                    return AutomationActionResult(false, message = "Lock Screen requires Android 9+.")
                }
            }
        }
        val ok = performGlobalAction(code)
        return if (ok) AutomationActionResult(true, message = "Executed global action: ${action.label}.")
        else AutomationActionResult(false, message = "Android rejected global action: ${action.label}.")
    }

    fun readVisibleScreenText(maxElements: Int = 120): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val lines = mutableListOf<String>()
        collectText(root, lines, maxElements)
        return lines.distinct()
    }


    private val indexedBounds = ConcurrentHashMap<Int, Rect>()

    fun seeScreenNumbered(maxItems: Int = 110): Pair<AutomationActionResult, JSONObject> {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window available to read.") to JSONObject()

        indexedBounds.clear()
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels.coerceAtLeast(1)
        val screenH = dm.heightPixels.coerceAtLeast(1)
        val density = dm.density.coerceAtLeast(1f)
        val pkg = root.packageName?.toString().orEmpty()

        data class UiEntry(
            val zone: String,
            val pos: String,
            val role: String,
            val label: String,
            val rect: Rect,
            val sortY: Int,
            val sortX: Int
        )

        val rawEntries = mutableListOf<UiEntry>()
        val seenKeys = HashSet<String>()
        val rect = Rect()

        fun cleanResourceHint(resId: String?): String {
            if (resId.isNullOrBlank()) return ""
            val shortName = resId.substringAfterLast('/').trim()
            if (shortName.isEmpty()) return ""
            return shortName.replace('_', ' ').replace('-', ' ').trim()
        }

        fun classifyRole(
            node: AccessibilityNodeInfo,
            label: String,
            resHint: String,
            r: Rect,
            zone: String
        ): String {
            val combined = "$label $resHint".lowercase()
            val cls = node.className?.toString()?.lowercase().orEmpty()
            val isImg = cls.contains("imageview") || cls.contains("imagebutton")
            val wDp = r.width() / density
            val hDp = r.height() / density
            val isSquareSmall = wDp in 26f..96f && hDp in 26f..96f && kotlin.math.abs(wDp - hDp) <= 18f
            val onFarLeft = r.centerX() < (screenW * 0.22f)

            return when {
                node.isEditable -> "INPUT BOX"
                combined.contains("more options") || combined.contains("overflow") || combined.contains("three dot") -> "3-DOT MENU"
                combined.contains("contact photo") || combined.contains("profile pic") || combined.contains("avatar") ||
                    combined.contains("profile photo") || (zone == "MAIN" && isImg && isSquareSmall && onFarLeft) -> "AVATAR/PROFILE-PIC"
                isImg -> "ICON BUTTON"
                cls.contains("button") -> "BUTTON"
                node.isClickable -> "TEXT/ROW"
                else -> "TEXT"
            }
        }

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || rawEntries.size >= maxItems) return
            if (node.isVisibleToUser) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val resHint = cleanResourceHint(node.viewIdResourceName)
                val cls = node.className?.toString()?.lowercase().orEmpty()
                val isInteractiveIcon = (node.isClickable || cls.contains("imagebutton") || cls.contains("imageview")) && resHint.isNotEmpty()

                val label = when {
                    text.isNotEmpty() && desc.isNotEmpty() && !desc.equals(text, ignoreCase = true) -> "$text ($desc)"
                    text.isNotEmpty() -> text
                    desc.isNotEmpty() -> desc
                    node.isEditable -> "Text Input Box"
                    isInteractiveIcon -> resHint
                    else -> ""
                }

                if (label.isNotEmpty()) {
                    node.getBoundsInScreen(rect)
                    if (!rect.isEmpty && rect.width() > 6 && rect.height() > 6) {
                        val cx = rect.centerX()
                        val cy = rect.centerY()
                        val zone = when {
                            cy < screenH * 0.13f -> "TOP"
                            cy > screenH * 0.87f -> "BOTTOM"
                            else -> "MAIN"
                        }
                        val hPos = when {
                            cx < screenW * 0.26f -> "left"
                            cx > screenW * 0.74f -> "right"
                            else -> "center"
                        }
                        val posTag = when (zone) {
                            "TOP" -> "top-$hPos"
                            "BOTTOM" -> "bottom-$hPos"
                            else -> hPos
                        }
                        val role = classifyRole(node, label, resHint, rect, zone)

                        // Skip decorative non-clickable text-less icons unless they have a clear role
                        val useful = text.isNotEmpty() || desc.isNotEmpty() || node.isEditable || node.isClickable || role == "3-DOT MENU" || role == "AVATAR/PROFILE-PIC"
                        if (useful) {
                            val dedupKey = "$role|${label.take(50)}@${cx / 24},${cy / 24}"
                            if (seenKeys.add(dedupKey)) {
                                rawEntries.add(
                                    UiEntry(
                                        zone = zone,
                                        pos = posTag,
                                        role = role,
                                        label = label.take(110),
                                        rect = Rect(rect),
                                        sortY = cy / 20,
                                        sortX = cx
                                    )
                                )
                            }
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) {
                if (rawEntries.size >= maxItems) break
                walk(node.getChild(i))
            }
        }

        walk(root)

        // Sort visually top-to-bottom, left-to-right inside each zone
        val topItems = rawEntries.filter { it.zone == "TOP" }.sortedWith(compareBy({ it.sortY }, { it.sortX }))
        val mainItems = rawEntries.filter { it.zone == "MAIN" }.sortedWith(compareBy({ it.sortY }, { it.sortX }))
        val bottomItems = rawEntries.filter { it.zone == "BOTTOM" }.sortedWith(compareBy({ it.sortY }, { it.sortX }))

        val sb = StringBuilder()
        var nextId = 1

        fun appendSection(title: String, items: List<UiEntry>) {
            if (items.isEmpty()) return
            sb.append("=== ").append(title).append(" ===\n")
            for (item in items) {
                val id = nextId++
                indexedBounds[id] = item.rect
                sb.append("[").append(id).append("] ")
                    .append(item.label)
                    .append(" [").append(item.role).append(" | ").append(item.pos).append("]\n")
            }
        }

        sb.append("ACTIVE APP: ").append(pkg).append("\n")
        appendSection("TOP BAR", topItems)
        appendSection("MAIN SCREEN", mainItems)
        appendSection("BOTTOM BAR", bottomItems)

        val total = nextId - 1
        val payload = JSONObject().apply {
            put("appPackage", pkg)
            put("elementCount", total)
            put("screenMap", sb.toString().trimEnd())
        }
        return AutomationActionResult(
            true,
            message = "Structured screen blueprint ready ($pkg): $total elements organized by TOP/MAIN/BOTTOM zones with exact positions and roles."
        ) to payload
    }

    fun tapElementById(id: Int): AutomationActionResult {
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(
                false,
                message = "Element ID [$id] not found. Call see_screen first to get current IDs."
            )
        val res = performTapCoordinates(rect.exactCenterX(), rect.exactCenterY())
        return if (res.success) {
            AutomationActionResult(true, message = "Tapped element [$id] at (${rect.centerX()}, ${rect.centerY()}).")
        } else res
    }

    fun inspectActiveScreen(maxElements: Int = 160): Pair<AutomationActionResult, JSONArray> {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window available to inspect.") to JSONArray()

        val arr = JSONArray()
        val rect = Rect()
        collectInteractiveNodes(root, arr, rect, maxElements)
        val pkg = root.packageName?.toString().orEmpty()
        return AutomationActionResult(
            true,
            message = "Inspected active app ($pkg): found ${arr.length()} UI elements with coordinates."
        ) to arr
    }

    fun performSwipe(direction: String): AutomationActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return AutomationActionResult(false, message = "Gesture swipe requires Android 7+.")
        }
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()

        val (startX, startY, endX, endY) = when (direction.trim().uppercase()) {
            // Scroll DOWN (see lower chats/videos) = finger moves bottom -> top
            "DOWN", "SCROLL_DOWN" -> arrayOf(w * 0.5f, h * 0.76f, w * 0.5f, h * 0.24f)
            // Scroll UP (see upper chats/videos) = finger moves top -> bottom
            "UP", "SCROLL_UP" -> arrayOf(w * 0.5f, h * 0.28f, w * 0.5f, h * 0.78f)
            // Swipe LEFT (next tab/story) = finger moves right -> left
            "LEFT" -> arrayOf(w * 0.85f, h * 0.5f, w * 0.15f, h * 0.5f)
            // Swipe RIGHT (previous tab) = finger moves left -> right
            "RIGHT" -> arrayOf(w * 0.15f, h * 0.5f, w * 0.85f, h * 0.5f)
            else -> arrayOf(w * 0.5f, h * 0.76f, w * 0.5f, h * 0.24f)
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 240L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(gesture, null, null)
        return if (dispatched) {
            AutomationActionResult(true, message = "Swiped screen $direction.")
        } else {
            AutomationActionResult(
                false,
                requiresPermission = true,
                message = "Gesture swipe failed. Toggle ZENITH Accessibility Service OFF and ON once so Android refreshes gesture permission."
            )
        }
    }

    fun performTapCoordinates(x: Float, y: Float): AutomationActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return AutomationActionResult(false, message = "Coordinate tap requires Android 7+.")
        }
        val dm = resources.displayMetrics
        val safeX = x.coerceIn(1f, (dm.widthPixels - 1).toFloat())
        val safeY = y.coerceIn(1f, (dm.heightPixels - 1).toFloat())

        val path = Path().apply { moveTo(safeX, safeY) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 45L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(gesture, null, null)
        return if (ok) {
            AutomationActionResult(true, message = "Tapped screen at (${safeX.toInt()}, ${safeY.toInt()}).")
        } else {
            AutomationActionResult(
                false,
                requiresPermission = true,
                message = "Coordinate tap failed. Re-enable ZENITH Accessibility Service in Android settings."
            )
        }
    }

    fun clickElementByText(query: String): AutomationActionResult {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window available to inspect.")
        val cleaned = query.trim()
        if (cleaned.isEmpty()) {
            return AutomationActionResult(false, message = "Target element text cannot be empty.")
        }

        val targetNode = findBestNodeByTextOrDesc(root, cleaned)
            ?: return AutomationActionResult(false, message = "No visible element matching \"$cleaned\" found on screen.")

        val rect = Rect()
        targetNode.getBoundsInScreen(rect)

        // 1. Prefer real touch gesture tap on the visible bounds (works reliably on WhatsApp chat rows & YouTube cards)
        if (!rect.isEmpty && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val tapRes = performTapCoordinates(rect.exactCenterX(), rect.exactCenterY())
            if (tapRes.success) {
                return AutomationActionResult(true, message = "Tapped \"$cleaned\" at (${rect.centerX()}, ${rect.centerY()}).")
            }
        }

        // 2. Fallback: Accessibility ACTION_CLICK on clickable ancestor
        var clickable: AccessibilityNodeInfo? = targetNode
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        if (clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            return AutomationActionResult(true, message = "Clicked \"$cleaned\".")
        }
        return AutomationActionResult(false, message = "Found \"$cleaned\" but could not tap it.")
    }

    private fun findBestNodeByTextOrDesc(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        var partialMatch: AccessibilityNodeInfo? = null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                if (text.equals(query, ignoreCase = true) || desc.equals(query, ignoreCase = true)) {
                    return node
                }
                if (partialMatch == null && (text.contains(query, ignoreCase = true) || desc.contains(query, ignoreCase = true))) {
                    partialMatch = node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return partialMatch
    }

    fun scrollScreen(forward: Boolean = true): AutomationActionResult {
        // Real finger swipe works on WhatsApp, YouTube, Instagram, and all RecyclerViews
        val swipeRes = performSwipe(if (forward) "DOWN" else "UP")
        if (swipeRes.success) return swipeRes

        val root = rootInActiveWindow ?: return swipeRes
        val scrollable = findFirstScrollable(root) ?: return swipeRes
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return if (scrollable.performAction(action)) {
            AutomationActionResult(true, message = "Scrolled ${if (forward) "down" else "up"}.")
        } else swipeRes
    }

    fun typeTextSmart(text: String, submit: Boolean = false): AutomationActionResult {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window to type into.")

        val targetInput = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditableNode(root)
            ?: return AutomationActionResult(
                false,
                message = "No text input box found on current screen. Open a chat or tap Search first."
            )

        targetInput.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        targetInput.performAction(AccessibilityNodeInfo.ACTION_CLICK)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val typed = targetInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!typed) {
            return AutomationActionResult(false, message = "Found input box but Android rejected text entry.")
        }

        if (submit) {
            val sendBtn = findNodeByTextOrDesc(root, "Send")
                ?: findNodeByTextOrDesc(root, "Search")
            if (sendBtn != null) {
                clickElementByText(sendBtn.contentDescription?.toString() ?: sendBtn.text?.toString() ?: "Send")
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                targetInput.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
        }
        return AutomationActionResult(true, message = if (submit) "Typed and submitted text." else "Entered text into input box.")
    }

    private fun collectInteractiveNodes(
        node: AccessibilityNodeInfo?,
        out: JSONArray,
        rect: Rect,
        limit: Int
    ) {
        if (node == null || out.length() >= limit) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val isUseful = text.isNotEmpty() || desc.isNotEmpty() || node.isEditable

        if (isUseful && node.isVisibleToUser) {
            node.getBoundsInScreen(rect)
            if (!rect.isEmpty) {
                out.put(JSONObject().apply {
                    if (text.isNotEmpty()) put("text", text.take(100))
                    if (desc.isNotEmpty() && desc != text) put("desc", desc.take(100))
                    put("clickable", node.isClickable)
                    put("editable", node.isEditable)
                    put("x", rect.centerX())
                    put("y", rect.centerY())
                })
            }
        }
        for (i in 0 until node.childCount) {
            if (out.length() >= limit) break
            collectInteractiveNodes(node.getChild(i), out, rect, limit)
        }
    }

    private fun findFirstEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditableNode(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun findFirstScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val found = findFirstScrollable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>, limit: Int) {
        if (node == null || out.size >= limit) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = text.ifEmpty { desc }
        if (label.isNotEmpty()) out.add(label.take(120))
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
