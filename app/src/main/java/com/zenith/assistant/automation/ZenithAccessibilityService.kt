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

    enum class GestureStatus { COMPLETED, CANCELLED, DISPATCH_FAILED, TIMEOUT, UNSUPPORTED_API }

    data class GestureOutcome(
        val status: GestureStatus,
        val detail: String
    ) {
        val succeeded: Boolean get() = status == GestureStatus.COMPLETED
    }

    private val indexedBounds = ConcurrentHashMap<Int, Rect>()

    @Volatile
    private var snapshotPackage: String = ""

    @Volatile
    private var snapshotTimestampMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isNotEmpty() && pkg != snapshotPackage && event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Window switched -> invalidate stale element bounds immediately
            indexedBounds.clear()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        indexedBounds.clear()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun isSensitivePackage(pkg: String): Boolean {
        val low = pkg.lowercase()
        return SENSITIVE_PACKAGE_KEYWORDS.any { low.contains(it) }
    }

    private fun validateSnapshotFreshness(): AutomationActionResult? {
        val currentPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (snapshotTimestampMs == 0L || indexedBounds.isEmpty()) {
            return AutomationActionResult(false, message = "No fresh screen snapshot available. Call see_screen first.")
        }
        if (currentPkg.isNotEmpty() && snapshotPackage.isNotEmpty() && currentPkg != snapshotPackage) {
            indexedBounds.clear()
            return AutomationActionResult(
                false,
                message = "Stale screen rejected: active app changed from $snapshotPackage to $currentPkg. Call see_screen first."
            )
        }
        val ageMs = System.currentTimeMillis() - snapshotTimestampMs
        if (ageMs > SNAPSHOT_TTL_MS) {
            indexedBounds.clear()
            return AutomationActionResult(
                false,
                message = "Stale screen rejected (${ageMs / 1000}s old). Call see_screen to refresh before interacting."
            )
        }
        return null
    }

    private suspend fun dispatchGestureAwait(
        gesture: GestureDescription,
        timeoutMs: Long
    ): GestureOutcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return GestureOutcome(GestureStatus.UNSUPPORTED_API, "Touch gestures require Android 7+.")
        }
        val outcome = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<GestureOutcome> { cont ->
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) {
                            cont.resume(GestureOutcome(GestureStatus.COMPLETED, "Gesture completed."))
                        }
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) {
                            cont.resume(GestureOutcome(GestureStatus.CANCELLED, "Gesture cancelled by OS or concurrent user touch."))
                        }
                    }
                }
                val queued = dispatchGesture(gesture, callback, null)
                if (!queued && cont.isActive) {
                    cont.resume(
                        GestureOutcome(
                            GestureStatus.DISPATCH_FAILED,
                            "Android rejected gesture dispatch. Re-enable ZENITH Accessibility Service."
                        )
                    )
                }
            }
        }
        return outcome ?: GestureOutcome(GestureStatus.TIMEOUT, "Gesture timed out after ${timeoutMs}ms without completion callback.")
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
        if (ok) indexedBounds.clear()
        return if (ok) AutomationActionResult(true, message = "Executed global action: ${action.label}.")
        else AutomationActionResult(false, message = "Android rejected global action: ${action.label}.")
    }

    fun readVisibleScreenText(maxElements: Int = 120): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val pkg = root.packageName?.toString().orEmpty()
        if (isSensitivePackage(pkg)) {
            return listOf("[PRIVACY GUARD: Screen reading blocked on sensitive app $pkg]")
        }
        val lines = mutableListOf<String>()
        collectText(root, lines, maxElements)
        return lines.distinct()
    }

    fun seeScreenNumbered(maxItems: Int = 130): Pair<AutomationActionResult, JSONObject> {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window available to read.") to JSONObject()

        val pkg = root.packageName?.toString().orEmpty()
        if (isSensitivePackage(pkg)) {
            indexedBounds.clear()
            val blocked = JSONObject().put("appPackage", pkg).put("privacyBlocked", true)
            return AutomationActionResult(
                false,
                message = "Privacy Guard blocked reading sensitive app ($pkg) so passwords/financial data are not sent to cloud models."
            ) to blocked
        }

        indexedBounds.clear()
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels.coerceAtLeast(1)
        val screenH = dm.heightPixels.coerceAtLeast(1)
        val density = dm.density.coerceAtLeast(1f)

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
            val shortName = resId.substringAfterLast('/').trim()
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
                val rawText = if (node.isPassword) "[REDACTED PASSWORD]" else node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val resHint = cleanResourceHint(node.viewIdResourceName)
                val cls = node.className?.toString()?.lowercase().orEmpty()
                val isInteractiveIcon = (node.isClickable || cls.contains("imagebutton") || cls.contains("imageview")) && resHint.isNotEmpty()

                val label = when {
                    rawText.isNotEmpty() && desc.isNotEmpty() && !desc.equals(rawText, ignoreCase = true) -> "$rawText ($desc)"
                    rawText.isNotEmpty() -> rawText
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
                        val useful = rawText.isNotEmpty() || desc.isNotEmpty() || node.isEditable || node.isClickable || role == "3-DOT MENU" || role == "AVATAR/PROFILE-PIC"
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

        sb.append("ACTIVE APP: ").append(pkg).append(" (").append(screenW).append("x").append(screenH).append(")\n")
        appendGroupedZone("TOP BAR", rawNodes.filter { it.zone == "TOP" })
        appendGroupedZone("MAIN SCREEN", rawNodes.filter { it.zone == "MAIN" })
        appendGroupedZone("BOTTOM / INPUT BAR", rawNodes.filter { it.zone == "BOTTOM" })

        snapshotPackage = pkg
        snapshotTimestampMs = System.currentTimeMillis()

        val total = nextId - 1
        val payload = JSONObject().apply {
            put("appPackage", pkg)
            put("elementCount", total)
            put("screenGraph", sb.toString().trimEnd())
        }
        return AutomationActionResult(
            true,
            message = "Verified screen graph ready ($pkg): $total elements."
        ) to payload
    }

    suspend fun tapElementById(id: Int): AutomationActionResult {
        validateSnapshotFreshness()?.let { return it }
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element ID [$id] not found. Call see_screen first.")
        val beforePkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        val res = performTapCoordinates(rect.exactCenterX(), rect.exactCenterY())
        if (!res.success) return res
        delay(180L)
        val afterPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        val pkgNote = if (afterPkg != beforePkg && afterPkg.isNotEmpty()) " Active app changed to $afterPkg." else ""
        return AutomationActionResult(true, message = "Verified tap completed on [$id] at (${rect.centerX()}, ${rect.centerY()}).$pkgNote")
    }

    suspend fun longPressElementById(id: Int, durationMs: Long = 800L): AutomationActionResult {
        validateSnapshotFreshness()?.let { return it }
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element ID [$id] not found. Call see_screen first.")
        val hold = durationMs.coerceIn(500L, 2500L)
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, hold)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val outcome = dispatchGestureAwait(gesture, timeoutMs = hold + 1800L)
        if (!outcome.succeeded) {
            return AutomationActionResult(
                false,
                requiresPermission = outcome.status == GestureStatus.DISPATCH_FAILED,
                message = "Long-press on [$id] did not complete (${outcome.status}): ${outcome.detail}"
            )
        }
        delay(220L)
        return AutomationActionResult(
            true,
            message = "Verified long-press completed on [$id] (${hold}ms). Call see_screen now to inspect newly opened action icons."
        )
    }

    suspend fun doubleTapElementById(id: Int): AutomationActionResult {
        validateSnapshotFreshness()?.let { return it }
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element ID [$id] not found. Call see_screen first.")
        val p1 = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val p2 = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 45L))
            .addStroke(GestureDescription.StrokeDescription(p2, 130L, 45L))
            .build()
        val outcome = dispatchGestureAwait(gesture, timeoutMs = 1800L)
        return if (outcome.succeeded) {
            AutomationActionResult(true, message = "Verified double-tap completed on [$id].")
        } else {
            AutomationActionResult(false, requiresPermission = outcome.status == GestureStatus.DISPATCH_FAILED, message = "Double-tap failed (${outcome.status}): ${outcome.detail}")
        }
    }

    suspend fun swipeElementById(id: Int, direction: String): AutomationActionResult {
        validateSnapshotFreshness()?.let { return it }
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element ID [$id] not found. Call see_screen first.")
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
        val outcome = dispatchGestureAwait(gesture, timeoutMs = 1800L)
        return if (outcome.succeeded) {
            delay(180L)
            AutomationActionResult(true, message = "Verified element [$id] swiped $direction.")
        } else {
            AutomationActionResult(false, requiresPermission = outcome.status == GestureStatus.DISPATCH_FAILED, message = "Element swipe failed (${outcome.status}): ${outcome.detail}")
        }
    }

    suspend fun dragBetweenElementIds(fromId: Int, toId: Int): AutomationActionResult {
        validateSnapshotFreshness()?.let { return it }
        val rFrom = indexedBounds[fromId]
            ?: return AutomationActionResult(false, message = "Source element [$fromId] not found.")
        val rTo = indexedBounds[toId]
            ?: return AutomationActionResult(false, message = "Target element [$toId] not found.")

        val path = Path().apply {
            moveTo(rFrom.exactCenterX(), rFrom.exactCenterY())
            lineTo(rTo.exactCenterX(), rTo.exactCenterY())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 450L))
            .build()
        val outcome = dispatchGestureAwait(gesture, timeoutMs = 2200L)
        return if (outcome.succeeded) {
            AutomationActionResult(true, message = "Verified drag from [$fromId] to [$toId] completed.")
        } else {
            AutomationActionResult(false, requiresPermission = outcome.status == GestureStatus.DISPATCH_FAILED, message = "Drag failed (${outcome.status}): ${outcome.detail}")
        }
    }

    suspend fun typeIntoElementById(id: Int, text: String, submit: Boolean = false): AutomationActionResult {
        validateSnapshotFreshness()?.let { return it }
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window to type into.")
        val targetRect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element ID [$id] not found. Call see_screen first.")

        var targetNode = findEditableNearRect(root, targetRect)
        if (targetNode == null) {
            // Tap coordinates, wait for focus to settle, then re-inspect editable focus
            val tap = performTapCoordinates(targetRect.exactCenterX(), targetRect.exactCenterY())
            if (!tap.success) return tap
            delay(200L)
            val refreshedRoot = rootInActiveWindow ?: return AutomationActionResult(false, message = "Window lost after tapping field [$id].")
            targetNode = refreshedRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditableNode(refreshedRoot)
        }
        if (targetNode == null) {
            return AutomationActionResult(false, message = "Element [$id] is not an editable text box and no input box gained focus.")
        }

        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) {
            return AutomationActionResult(false, message = "Android rejected ACTION_SET_TEXT on field [$id].")
        }

        // Verify typed text actually appeared
        delay(120L)
        targetNode.refresh()
        val observedText = targetNode.text?.toString().orEmpty()
        val verifiedTyped = observedText.contains(text.take(24), ignoreCase = true) || targetNode.isPassword

        if (!submit) {
            return if (verifiedTyped) {
                AutomationActionResult(true, message = "Verified text entered in field [$id] (not submitted).")
            } else {
                AutomationActionResult(false, message = "ACTION_SET_TEXT ran on [$id], but observed field text was \"$observedText\". Call see_screen to verify.")
            }
        }

        val submitResult = submitActiveField(rootInActiveWindow ?: root, targetNode)
        return if (submitResult.first) {
            AutomationActionResult(true, message = submitResult.second)
        } else {
            AutomationActionResult(false, message = submitResult.second)
        }
    }

    fun clearFocusedText(): AutomationActionResult {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window.")
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditableNode(root)
            ?: return AutomationActionResult(false, message = "No text input box found to clear.")
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (ok) AutomationActionResult(true, message = "Cleared text input box.")
        else AutomationActionResult(false, message = "Could not clear text input box.")
    }

    fun inspectActiveScreen(maxElements: Int = 120): Pair<AutomationActionResult, JSONArray> {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window available to inspect.") to JSONArray()
        val pkg = root.packageName?.toString().orEmpty()
        if (isSensitivePackage(pkg)) {
            return AutomationActionResult(false, message = "Privacy Guard blocked inspecting sensitive app ($pkg).") to JSONArray()
        }
        val arr = JSONArray()
        val rect = Rect()
        collectInteractiveNodes(root, arr, rect, maxElements)
        return AutomationActionResult(true, message = "Inspected active app ($pkg): ${arr.length()} elements.") to arr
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
        val stroke = GestureDescription.StrokeDescription(path, 0L, 240L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val outcome = dispatchGestureAwait(gesture, timeoutMs = 1800L)
        return if (outcome.succeeded) {
            indexedBounds.clear()
            delay(150L)
            AutomationActionResult(true, message = "Verified swipe $direction completed.")
        } else {
            AutomationActionResult(
                false,
                requiresPermission = outcome.status == GestureStatus.DISPATCH_FAILED,
                message = "Swipe $direction failed (${outcome.status}): ${outcome.detail}"
            )
        }
    }

    suspend fun performTapCoordinates(x: Float, y: Float): AutomationActionResult {
        val dm = resources.displayMetrics
        val safeX = x.coerceIn(1f, (dm.widthPixels - 1).toFloat())
        val safeY = y.coerceIn(1f, (dm.heightPixels - 1).toFloat())

        val path = Path().apply { moveTo(safeX, safeY) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 45L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val outcome = dispatchGestureAwait(gesture, timeoutMs = 1500L)
        return if (outcome.succeeded) {
            AutomationActionResult(true, message = "Verified tap completed at (${safeX.toInt()}, ${safeY.toInt()}).")
        } else {
            AutomationActionResult(
                false,
                requiresPermission = outcome.status == GestureStatus.DISPATCH_FAILED,
                message = "Coordinate tap failed (${outcome.status}): ${outcome.detail}"
            )
        }
    }

    suspend fun findAndTapSmart(query: String, preferProfile: Boolean = false): AutomationActionResult {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window available.")
        val pkg = root.packageName?.toString().orEmpty()
        if (isSensitivePackage(pkg)) {
            return AutomationActionResult(false, message = "Privacy Guard blocked interacting with sensitive app ($pkg).")
        }
        val rawQuery = query.trim()
        if (rawQuery.isEmpty()) {
            return AutomationActionResult(false, message = "Target name cannot be empty.")
        }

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
                        if (score >= 0.56) {
                            if (isAvatar && !preferProfile) score -= 0.65
                            else if (isAvatar && preferProfile) score += 0.25
                            else if (!isImg && rect.centerX() >= screenW * 0.22f) score += 0.12
                            if (score >= 0.56) {
                                candidates.add(Candidate(node, label, Rect(rect), score))
                            }
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i))
            }
        }

        walk(root)
        if (candidates.isEmpty()) {
            return AutomationActionResult(false, message = "No visible item matching \"$rawQuery\" found on current screen.")
        }

        val sorted = candidates.sortedByDescending { it.score }
        val distinctTop = mutableListOf<Candidate>()
        for (cand in sorted) {
            val isSameRow = distinctTop.any {
                kotlin.math.abs(it.rect.centerY() - cand.rect.centerY()) < (42f * density)
            }
            if (!isSameRow) distinctTop.add(cand)
            if (distinctTop.size >= 4) break
        }

        // Ambiguity detection: refuse to silently pick the wrong person/item
        if (distinctTop.size >= 2 && (distinctTop[0].score - distinctTop[1].score) < 0.12) {
            val options = distinctTop.take(3).joinToString(", ") { "\"${it.label}\"" }
            return AutomationActionResult(
                false,
                message = "Ambiguous match for \"$rawQuery\" — multiple visible items match closely: $options. Ask the user to clarify which one to open."
            )
        }

        val best = distinctTop.first()
        val tapRes = performTapCoordinates(best.rect.exactCenterX(), best.rect.exactCenterY())
        if (tapRes.success) {
            delay(180L)
            return AutomationActionResult(
                true,
                message = "Verified tap on \"${best.label}\" (matched \"$rawQuery\") at (${best.rect.centerX()}, ${best.rect.centerY()})."
            )
        }

        var clickable: AccessibilityNodeInfo? = best.node
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        if (clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            return AutomationActionResult(true, message = "Verified accessibility click on \"${best.label}\".")
        }
        return AutomationActionResult(false, message = "Found \"${best.label}\" but both gesture tap and accessibility click failed.")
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
        return if (scrollable.performAction(action)) {
            AutomationActionResult(true, message = "Scrolled ${if (forward) "down" else "up"}.")
        } else swipeRes
    }

    suspend fun typeTextSmart(text: String, submit: Boolean = false): AutomationActionResult {
        val root = rootInActiveWindow
            ?: return AutomationActionResult(false, message = "No active window to type into.")
        val pkg = root.packageName?.toString().orEmpty()
        if (isSensitivePackage(pkg)) {
            return AutomationActionResult(false, message = "Privacy Guard blocked typing into sensitive app ($pkg).")
        }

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
            return AutomationActionResult(false, message = "Found input box but Android rejected ACTION_SET_TEXT.")
        }

        delay(120L)
        targetInput.refresh()
        val observed = targetInput.text?.toString().orEmpty()
        val textVerified = observed.contains(text.take(24), ignoreCase = true) || targetInput.isPassword

        if (!submit) {
            return if (textVerified) {
                AutomationActionResult(true, message = "Verified text typed into input box (not sent).")
            } else {
                AutomationActionResult(false, message = "Typed action executed but input box shows \"$observed\". Call see_screen to confirm.")
            }
        }

        val submitOutcome = submitActiveField(rootInActiveWindow ?: root, targetInput)
        return AutomationActionResult(submitOutcome.first, message = submitOutcome.second)
    }

    private suspend fun submitActiveField(
        root: AccessibilityNodeInfo,
        inputNode: AccessibilityNodeInfo
    ): Pair<Boolean, String> {
        delay(160L)
        val freshRoot = rootInActiveWindow ?: root
        val sendNode = findSubmitButton(freshRoot)
        var actionDispatched = false

        if (sendNode != null) {
            val r = Rect()
            sendNode.getBoundsInScreen(r)
            if (!r.isEmpty) {
                val tap = performTapCoordinates(r.exactCenterX(), r.exactCenterY())
                actionDispatched = tap.success
            }
            if (!actionDispatched) {
                var clickable: AccessibilityNodeInfo? = sendNode
                while (clickable != null && !clickable.isClickable) clickable = clickable.parent
                actionDispatched = clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            actionDispatched = inputNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }

        if (!actionDispatched) {
            return false to "Text was typed, but Send/Search button was not found or failed to trigger. Call see_screen and tap Send manually."
        }

        delay(260L)
        inputNode.refresh()
        val remaining = inputNode.text?.toString()?.trim().orEmpty()
        return if (remaining.isEmpty()) {
            true to "Verified: text submitted and input box cleared."
        } else {
            true to "Submit button triggered (input box still contains \"${remaining.take(30)}\" — call see_screen to confirm delivery)."
        }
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
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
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
                    val dx = (r.centerX() - target.centerX()).toDouble()
                    val dy = (r.centerY() - target.centerY()).toDouble()
                    val dist = kotlin.math.hypot(dx, dy)
                    if (dist < bestDist && (Rect.intersects(r, target) || dist < 140.0)) {
                        bestDist = dist
                        best = n
                    }
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return best
    }

    private fun collectInteractiveNodes(
        node: AccessibilityNodeInfo?,
        out: JSONArray,
        rect: Rect,
        limit: Int
    ) {
        if (node == null || out.length() >= limit) return
        val text = if (node.isPassword) "[REDACTED]" else node.text?.toString()?.trim().orEmpty()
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
        val text = if (node.isPassword) "[REDACTED]" else node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = text.ifEmpty { desc }
        if (label.isNotEmpty()) out.add(label.take(120))
        for (i in 0 until node.childCount) {
            if (out.size >= limit) break
            collectText(node.getChild(i), out, limit)
        }
    }

    companion object {
        private const val SNAPSHOT_TTL_MS = 20_000L

        private val SUBMIT_LABELS = setOf(
            "send", "search", "submit",
            "بھیجیں", "تلاش", "भेजें", "खोजें"
        )

        private val SENSITIVE_PACKAGE_KEYWORDS = listOf(
            "1password", "bitwarden", "keepass", "lastpass", "dashlane",
            "authenticator", "easypaisa", "jazzcash", "sadapay", "nayapay",
            "hblmobile", "meezanbank", "ubldigital", "alfalah", "paytm", "phonepe",
            "google.android.apps.walletnfcrel"
        )

        @Volatile
        var instance: ZenithAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null

        fun normalizePhonetic(input: String): String {
            var s = input.lowercase()
                .replace(Regex("[^a-z0-9\\u0600-\\u06FF ]"), " ")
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

        fun phoneticMatchScore(rawQuery: String, normQuery: String, rawLabel: String): Double {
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
            val avgWordSim = wordSimSum / qWords.size
            return maxOf(fullSim, avgWordSim * 0.94)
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
