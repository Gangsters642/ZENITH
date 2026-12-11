package com.zenith.assistant.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

class ZenithAccessibilityService : AccessibilityService() {

    private val indexedBounds = ConcurrentHashMap<Int, Rect>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Keep indexedBounds intact across harmless overlay/HUD updates; refreshed on every see_screen()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        indexedBounds.clear()
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * Synchronous gesture executor: suspends until Android fires GestureResultCallback.onCompleted()
     * so taps, long-presses, and swipes actually finish BEFORE the next step runs.
     */
    private suspend fun dispatchGestureAwait(
        gesture: GestureDescription,
        timeoutMs: Long
    ): Pair<Boolean, String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false to "Touch gestures require Android 7+."
        }
        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Pair<Boolean, String>> { cont ->
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true to "completed")
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false to "Gesture cancelled by system or user touch.")
                    }
                }
                val dispatched = dispatchGesture(gesture, callback, null)
                if (!dispatched && cont.isActive) {
                    cont.resume(false to "Android rejected gesture dispatch. Re-enable ZENITH Accessibility Service.")
                }
            }
        }
        return result ?: (false to "Gesture timed out after ${timeoutMs}ms.")
    }

    fun executeGlobalAction(action: GlobalActionType): AutomationActionResult {
        val code = when (action) {
            GlobalActionType.HOME -> GLOBAL_ACTION_HOME
            GlobalActionType.BACK -> GLOBAL_ACTION_BACK
            GlobalActionType.RECENTS -> GLOBAL_ACTION_RECENTS
            GlobalActionType.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            GlobalActionType.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
            GlobalActionType.LOCK_SCREEN -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN
                else return AutomationActionResult(false, message = "Lock Screen requires Android 9+.")
            }
        }
        val ok = performGlobalAction(code)
        return if (ok) AutomationActionResult(true, message = "Executed ${action.label}.")
        else AutomationActionResult(false, message = "Android rejected ${action.label}.")
    }

    fun readVisibleScreenText(maxElements: Int = 120): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val lines = mutableListOf<String>()
        collectText(root, lines, maxElements)
        return lines.distinct()
    }

    fun seeScreenNumbered(maxItems: Int = 125): Pair<AutomationActionResult, JSONObject> {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window available to read.") to JSONObject()

        indexedBounds.clear()
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels.coerceAtLeast(1)
        val screenH = dm.heightPixels.coerceAtLeast(1)
        val density = dm.density.coerceAtLeast(1f)
        val pkg = root.packageName?.toString().orEmpty()

        data class UiNode(
            val zone: String,
            val pos: String,
            val role: String,
            val label: String,
            val flags: String,
            val rect: Rect,
            val cy: Int,
            val cx: Int
        )

        val rawNodes = mutableListOf<UiNode>()
        val seenKeys = HashSet<String>()
        val rect = Rect()

        fun cleanResourceHint(resId: String?): String {
            if (resId.isNullOrBlank()) return ""
            return resId.substringAfterLast('/').replace('_', ' ').replace('-', ' ').trim()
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
                node.isPassword -> "PASSWORD BOX"
                node.isEditable -> "INPUT BOX"
                combined.contains("more options") || combined.contains("overflow") || combined.contains("three dot") -> "3-DOT MENU"
                combined.contains("contact photo") || combined.contains("profile pic") || combined.contains("avatar") ||
                    combined.contains("profile photo") || (zone == "MAIN" && isImg && isSquareSmall && onFarLeft) -> "AVATAR/PROFILE-PIC"
                isImg -> "ICON"
                cls.contains("button") -> "BUTTON"
                node.isClickable -> "ROW/TEXT"
                else -> "TEXT"
            }
        }

        fun walk(node: AccessibilityNodeInfo?, parentLongClickable: Boolean) {
            if (node == null || rawNodes.size >= maxItems) return
            val isLong = node.isLongClickable || parentLongClickable
            if (node.isVisibleToUser) {
                val text = if (node.isPassword) "[PASSWORD]" else node.text?.toString()?.trim().orEmpty()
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
                            cy > screenH * 0.86f -> "BOTTOM"
                            else -> "MAIN"
                        }
                        val hPos = when {
                            cx < screenW * 0.28f -> "left"
                            cx > screenW * 0.72f -> "right"
                            else -> "center"
                        }
                        val posTag = when (zone) {
                            "TOP" -> "top-$hPos"
                            "BOTTOM" -> "bottom-$hPos"
                            else -> hPos
                        }
                        val role = classifyRole(node, label, resHint, rect, zone)
                        val useful = text.isNotEmpty() || desc.isNotEmpty() || node.isEditable || node.isClickable || role == "3-DOT MENU" || role == "AVATAR/PROFILE-PIC"
                        if (useful) {
                            val dedupKey = "$role|${label.take(50)}@${cx / 22},${cy / 22}"
                            if (seenKeys.add(dedupKey)) {
                                val flagList = mutableListOf<String>()
                                if (isLong && zone == "MAIN") flagList.add("hold")
                                if (node.isSelected) flagList.add("SELECTED")
                                rawNodes.add(
                                    UiNode(
                                        zone = zone,
                                        pos = posTag,
                                        role = role,
                                        label = label.take(105),
                                        flags = if (flagList.isEmpty()) "" else " | " + flagList.joinToString(","),
                                        rect = Rect(rect),
                                        cy = cy,
                                        cx = cx
                                    )
                                )
                            }
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) {
                if (rawNodes.size >= maxItems) break
                walk(node.getChild(i), isLong)
            }
        }

        walk(root, false)

        val rowTolerancePx = (26f * density).toInt().coerceAtLeast(35)
        val sb = StringBuilder()
        var nextId = 1

        fun appendGroupedZone(title: String, items: List<UiNode>) {
            if (items.isEmpty()) return
            sb.append("=== ").append(title).append(" ===\n")
            val sorted = items.sortedWith(compareBy({ it.cy }, { it.cx }))
            val rows = mutableListOf<MutableList<UiNode>>()
            for (item in sorted) {
                val lastRow = rows.lastOrNull()
                if (lastRow != null && kotlin.math.abs(item.cy - lastRow.first().cy) <= rowTolerancePx) {
                    lastRow.add(item)
                } else {
                    rows.add(mutableListOf(item))
                }
            }
            rows.forEachIndexed { rIdx, row ->
                row.sortBy { it.cx }
                sb.append("  Row ").append(rIdx + 1).append(": ")
                row.forEachIndexed { cIdx, item ->
                    val id = nextId++
                    indexedBounds[id] = item.rect
                    if (cIdx > 0) sb.append("  |  ")
                    sb.append("[").append(id).append("] ")
                        .append(item.label)
                        .append(" <").append(item.role).append(" | ").append(item.pos).append(item.flags).append(">")
                }
                sb.append("\n")
            }
        }

        sb.append("ACTIVE APP: ").append(pkg).append("\n")
        appendGroupedZone("TOP BAR", rawNodes.filter { it.zone == "TOP" })
        appendGroupedZone("MAIN SCREEN", rawNodes.filter { it.zone == "MAIN" })
        appendGroupedZone("BOTTOM / INPUT BAR", rawNodes.filter { it.zone == "BOTTOM" })

        val total = nextId - 1
        val payload = JSONObject().apply {
            put("appPackage", pkg)
            put("elementCount", total)
            put("screenGraph", sb.toString().trimEnd())
        }
        return AutomationActionResult(
            true,
            message = "Screen ready ($pkg): $total elements."
        ) to payload
    }

    suspend fun tapElementById(id: Int): AutomationActionResult {
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call see_screen first.")
        val res = performTapCoordinates(rect.exactCenterX(), rect.exactCenterY())
        if (res.success) delay(180L)
        return res
    }

    suspend fun longPressElementById(id: Int, durationMs: Long = 800L): AutomationActionResult {
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call see_screen first.")
        val hold = durationMs.coerceIn(550L, 2500L)
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, hold))
            .build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = hold + 1800L)
        if (!ok) {
            return AutomationActionResult(false, requiresPermission = detail.contains("Accessibility"), message = "Long-press failed: $detail")
        }
        delay(260L)
        return AutomationActionResult(
            true,
            message = "Long-press completed on [$id]. Call see_screen immediately to inspect newly opened TOP BAR icons (Delete, Copy, Forward, Reply, 3-dot)."
        )
    }

    suspend fun doubleTapElementById(id: Int): AutomationActionResult {
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call see_screen first.")
        val p1 = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val p2 = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 45L))
            .addStroke(GestureDescription.StrokeDescription(p2, 130L, 45L))
            .build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 1600L)
        return if (ok) AutomationActionResult(true, message = "Double-tapped [$id].")
        else AutomationActionResult(false, message = "Double-tap failed: $detail")
    }

    suspend fun swipeElementById(id: Int, direction: String): AutomationActionResult {
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call see_screen first.")
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val sx = rect.exactCenterX().coerceIn(20f, w - 20f)
        val sy = rect.exactCenterY().coerceIn(20f, h - 20f)

        val (ex, ey) = when (direction.trim().uppercase()) {
            "RIGHT" -> (sx + w * 0.48f).coerceAtMost(w - 12f) to sy
            "LEFT" -> (sx - w * 0.48f).coerceAtLeast(12f) to sy
            "UP" -> sx to (sy - h * 0.32f).coerceAtLeast(24f)
            "DOWN" -> sx to (sy + h * 0.32f).coerceAtMost(h - 24f)
            else -> (sx + w * 0.48f).coerceAtMost(w - 12f) to sy
        }

        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
            .build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 1800L)
        if (ok) delay(180L)
        return if (ok) AutomationActionResult(true, message = "Swiped element [$id] $direction.")
        else AutomationActionResult(false, message = "Element swipe failed: $detail")
    }

    suspend fun dragBetweenElementIds(fromId: Int, toId: Int): AutomationActionResult {
        val rFrom = indexedBounds[fromId] ?: return AutomationActionResult(false, message = "Source [$fromId] not found.")
        val rTo = indexedBounds[toId] ?: return AutomationActionResult(false, message = "Target [$toId] not found.")
        val path = Path().apply {
            moveTo(rFrom.exactCenterX(), rFrom.exactCenterY())
            lineTo(rTo.exactCenterX(), rTo.exactCenterY())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 450L))
            .build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 2200L)
        return if (ok) AutomationActionResult(true, message = "Dragged [$fromId] to [$toId].")
        else AutomationActionResult(false, message = "Drag failed: $detail")
    }

    suspend fun typeIntoElementById(id: Int, text: String, submit: Boolean = false): AutomationActionResult {
        val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
        val targetRect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call see_screen first.")

        var targetNode = findEditableNearRect(root, targetRect)
        if (targetNode == null) {
            val tap = performTapCoordinates(targetRect.exactCenterX(), targetRect.exactCenterY())
            if (!tap.success) return tap
            delay(220L)
            val freshRoot = rootInActiveWindow ?: return AutomationActionResult(false, message = "Window lost after tapping [$id].")
            targetNode = freshRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditableNode(freshRoot)
        }
        if (targetNode == null) {
            return AutomationActionResult(false, message = "No editable input box found at [$id].")
        }

        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) return AutomationActionResult(false, message = "Could not set text in field [$id].")

        delay(150L)
        if (!submit) {
            return AutomationActionResult(true, message = "Typed text in field [$id] (not sent).")
        }
        val (sent, msg) = submitActiveField(rootInActiveWindow ?: root, targetNode)
        return AutomationActionResult(sent, message = msg)
    }

    fun clearFocusedText(): AutomationActionResult {
        val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditableNode(root)
            ?: return AutomationActionResult(false, message = "No text input box found to clear.")
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        }
        return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            AutomationActionResult(true, message = "Cleared text input box.")
        } else {
            AutomationActionResult(false, message = "Could not clear text input box.")
        }
    }

    fun inspectActiveScreen(maxElements: Int = 120): Pair<AutomationActionResult, JSONArray> {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window.") to JSONArray()
        val arr = JSONArray()
        val rect = Rect()
        collectInteractiveNodes(root, arr, rect, maxElements)
        val pkg = root.packageName?.toString().orEmpty()
        return AutomationActionResult(true, message = "Inspected ($pkg): ${arr.length()} elements.") to arr
    }

    suspend fun performSwipe(direction: String): AutomationActionResult {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()

        val (startX, startY, endX, endY) = when (direction.trim().uppercase()) {
            "DOWN", "SCROLL_DOWN" -> arrayOf(w * 0.5f, h * 0.76f, w * 0.5f, h * 0.24f)
            "UP", "SCROLL_UP" -> arrayOf(w * 0.5f, h * 0.28f, w * 0.5f, h * 0.78f)
            "LEFT" -> arrayOf(w * 0.85f, h * 0.5f, w * 0.15f, h * 0.5f)
            "RIGHT" -> arrayOf(w * 0.15f, h * 0.5f, w * 0.85f, h * 0.5f)
            else -> arrayOf(w * 0.5f, h * 0.76f, w * 0.5f, h * 0.24f)
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 240L))
            .build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 1800L)
        if (ok) delay(140L)
        return if (ok) AutomationActionResult(true, message = "Swiped $direction.")
        else AutomationActionResult(false, requiresPermission = detail.contains("Accessibility"), message = "Swipe failed: $detail")
    }

    suspend fun performTapCoordinates(x: Float, y: Float): AutomationActionResult {
        val dm = resources.displayMetrics
        val safeX = x.coerceIn(1f, (dm.widthPixels - 1).toFloat())
        val safeY = y.coerceIn(1f, (dm.heightPixels - 1).toFloat())

        val path = Path().apply { moveTo(safeX, safeY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
            .build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 1500L)
        return if (ok) AutomationActionResult(true, message = "Tapped at (${safeX.toInt()}, ${safeY.toInt()}).")
        else AutomationActionResult(false, requiresPermission = detail.contains("Accessibility"), message = "Tap failed: $detail")
    }

    suspend fun findAndTapSmart(query: String, preferProfile: Boolean = false): AutomationActionResult {
        val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
        val rawQuery = query.trim()
        if (rawQuery.isEmpty()) return AutomationActionResult(false, message = "Target name cannot be empty.")

        val dm = resources.displayMetrics
        val screenW = dm.widthPixels.coerceAtLeast(1)
        val density = dm.density.coerceAtLeast(1f)
        val normQuery = normalizePhonetic(rawQuery)

        data class Candidate(
            val node: AccessibilityNodeInfo,
            val label: String,
            val rect: Rect,
            val score: Double
        )

        val candidates = mutableListOf<Candidate>()
        val rect = Rect()

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isVisibleToUser && !node.isPassword) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val label = text.ifEmpty { desc }
                if (label.isNotEmpty() && label.length <= 120) {
                    node.getBoundsInScreen(rect)
                    if (!rect.isEmpty && rect.width() > 6 && rect.height() > 6) {
                        val cls = node.className?.toString()?.lowercase().orEmpty()
                        val isImg = cls.contains("imageview") || cls.contains("imagebutton")
                        val wDp = rect.width() / density
                        val hDp = rect.height() / density
                        val isSmallSquare = wDp in 24f..98f && hDp in 24f..98f && kotlin.math.abs(wDp - hDp) <= 20f
                        val isFarLeft = rect.centerX() < (screenW * 0.24f)
                        val lowerAll = "$label ${node.viewIdResourceName.orEmpty()}".lowercase()
                        val isAvatar = lowerAll.contains("profile") || lowerAll.contains("avatar") ||
                            lowerAll.contains("contact photo") || (isImg && isSmallSquare && isFarLeft)

                        var score = phoneticMatchScore(rawQuery, normQuery, label)
                        if (score >= 0.54) {
                            if (isAvatar && !preferProfile) score -= 0.65
                            else if (isAvatar && preferProfile) score += 0.25
                            else if (!isImg && rect.centerX() >= screenW * 0.22f) score += 0.12
                            if (score >= 0.54) {
                                candidates.add(Candidate(node, label, Rect(rect), score))
                            }
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }

        walk(root)
        val best = candidates.maxByOrNull { it.score }
            ?: return AutomationActionResult(false, message = "No visible item matching \"$rawQuery\" on screen. Try swipe_screen(DOWN) or Search.")

        val tapRes = performTapCoordinates(best.rect.exactCenterX(), best.rect.exactCenterY())
        if (tapRes.success) {
            delay(200L)
            return AutomationActionResult(true, message = "Opened \"${best.label}\".")
        }

        var clickable: AccessibilityNodeInfo? = best.node
        while (clickable != null && !clickable.isClickable) clickable = clickable.parent
        if (clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            delay(180L)
            return AutomationActionResult(true, message = "Opened \"${best.label}\".")
        }
        return AutomationActionResult(false, message = "Found \"${best.label}\" but tap failed.")
    }

    suspend fun clickElementByText(query: String): AutomationActionResult {
        return findAndTapSmart(query, preferProfile = false)
    }

    suspend fun scrollScreen(forward: Boolean = true): AutomationActionResult {
        val swipeRes = performSwipe(if (forward) "DOWN" else "UP")
        if (swipeRes.success) return swipeRes
        val root = rootInActiveWindow ?: return swipeRes
        val scrollable = findFirstScrollable(root) ?: return swipeRes
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return if (scrollable.performAction(action)) AutomationActionResult(true, message = "Scrolled.") else swipeRes
    }

    suspend fun typeTextSmart(text: String, submit: Boolean = false): AutomationActionResult {
        val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
        val targetInput = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditableNode(root)
            ?: return AutomationActionResult(false, message = "No text input box visible on screen.")

        targetInput.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        targetInput.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val typed = targetInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!typed) return AutomationActionResult(false, message = "Could not set text in input box.")

        delay(160L)
        if (!submit) return AutomationActionResult(true, message = "Typed text (not sent).")

        val (sent, msg) = submitActiveField(rootInActiveWindow ?: root, targetInput)
        return AutomationActionResult(sent, message = msg)
    }

    private suspend fun submitActiveField(
        root: AccessibilityNodeInfo,
        inputNode: AccessibilityNodeInfo
    ): Pair<Boolean, String> {
        delay(180L)
        val freshRoot = rootInActiveWindow ?: root
        val sendNode = findSubmitButton(freshRoot)
        var dispatched = false

        if (sendNode != null) {
            val r = Rect()
            sendNode.getBoundsInScreen(r)
            if (!r.isEmpty) {
                dispatched = performTapCoordinates(r.exactCenterX(), r.exactCenterY()).success
            }
            if (!dispatched) {
                var c: AccessibilityNodeInfo? = sendNode
                while (c != null && !c.isClickable) c = c.parent
                dispatched = c?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            dispatched = inputNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }

        if (!dispatched) {
            return false to "Text typed, but Send button was not found. Call see_screen and tap Send."
        }
        delay(220L)
        return true to "Typed and sent successfully."
    }

    private fun findSubmitButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser && !n.isEditable) {
                val text = n.text?.toString()?.trim()?.lowercase().orEmpty()
                val desc = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                val resId = n.viewIdResourceName?.substringAfterLast('/')?.lowercase().orEmpty()
                val isSendLabel = SUBMIT_LABELS.any { text == it || desc == it || desc.startsWith("$it ") }
                val isSendRes = resId == "send" || resId.contains("send_btn") || resId.contains("send_button") || resId == "search_go_btn"
                if ((isSendLabel || isSendRes) && (n.isClickable || n.parent?.isClickable == true)) {
                    return n
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun findEditableNearRect(root: AccessibilityNodeInfo, target: Rect): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestDist = Double.MAX_VALUE
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser && n.isEditable) {
                n.getBoundsInScreen(r)
                if (!r.isEmpty) {
                    val dist = kotlin.math.hypot((r.centerX() - target.centerX()).toDouble(), (r.centerY() - target.centerY()).toDouble())
                    if (dist < bestDist && (Rect.intersects(r, target) || dist < 140.0)) {
                        bestDist = dist
                        best = n
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return best
    }

    private fun collectInteractiveNodes(node: AccessibilityNodeInfo?, out: JSONArray, rect: Rect, limit: Int) {
        if (node == null || out.length() >= limit) return
        val text = if (node.isPassword) "[PASSWORD]" else node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if ((text.isNotEmpty() || desc.isNotEmpty() || node.isEditable) && node.isVisibleToUser) {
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
            findFirstEditableNode(node.getChild(i))?.let { return it }
        }
        return null
    }

    private fun findFirstScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            findFirstScrollable(node.getChild(i))?.let { return it }
        }
        return null
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>, limit: Int) {
        if (node == null || out.size >= limit) return
        val text = if (node.isPassword) "[PASSWORD]" else node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = text.ifEmpty { desc }
        if (label.isNotEmpty()) out.add(label.take(120))
        for (i in 0 until node.childCount) {
            if (out.size >= limit) break
            collectText(node.getChild(i), out, limit)
        }
    }

    companion object {
        private val SUBMIT_LABELS = setOf("send", "search", "submit", "بھیجیں", "تلاش", "भेजें", "खोजें")

        @Volatile
        var instance: ZenithAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null

        private fun normalizePhonetic(input: String): String {
            var s = input.lowercase()
                .replace(Regex("[^a-z0-9\\u0600-\\u06FF\\u0900-\\u097F ]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            s = s.replace("ph", "f")
                .replace("ck", "k")
                .replace("ee", "i")
                .replace("oo", "u")
                .replace("aa", "a")
                .replace(Regex("(.)\\1+"), "$1")
                .replace("er", "a")
                .replace("ar", "a")
                .replace("z", "s")
                .replace("w", "v")
                .replace("c", "k")
            return s.trim()
        }

        private fun phoneticMatchScore(rawQuery: String, normQuery: String, rawLabel: String): Double {
            val qLow = rawQuery.lowercase().trim()
            val lLow = rawLabel.lowercase().trim()
            if (lLow == qLow) return 1.0
            if (lLow.startsWith(qLow) || qLow.startsWith(lLow)) return 0.94
            if (lLow.contains(qLow)) return 0.88

            val normLabel = normalizePhonetic(rawLabel)
            if (normLabel.isEmpty() || normQuery.isEmpty()) return 0.0
            if (normLabel == normQuery) return 0.96
            if (normLabel.contains(normQuery)) return 0.86

            val fullSim = levenshteinSim(normQuery, normLabel)
            val qWords = normQuery.split(" ").filter { it.isNotBlank() }
            val lWords = normLabel.split(" ").filter { it.isNotBlank() }
            if (qWords.isEmpty() || lWords.isEmpty()) return fullSim

            var wordSimSum = 0.0
            for (qw in qWords) {
                val bestW = lWords.maxOf { lw ->
                    if (lw.contains(qw) || qw.contains(lw)) 0.90 else levenshteinSim(qw, lw)
                }
                wordSimSum += bestW
            }
            return maxOf(fullSim, (wordSimSum / qWords.size) * 0.94)
        }

        private fun levenshteinSim(a: String, b: String): Double {
            val maxLen = maxOf(a.length, b.length)
            if (maxLen == 0) return 1.0
            val prev = IntArray(b.length + 1) { it }
            val curr = IntArray(b.length + 1)
            for (i in 1..a.length) {
                curr[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
                }
                for (j in 0..b.length) prev[j] = curr[j]
            }
            return 1.0 - (prev[b.length].toDouble() / maxLen.toDouble())
        }
    }
}
