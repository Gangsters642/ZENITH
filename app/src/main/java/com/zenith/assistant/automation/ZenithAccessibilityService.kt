package com.zenith.assistant.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

class ZenithAccessibilityService : AccessibilityService() {

    private val indexedBounds = ConcurrentHashMap<Int, Rect>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var autoScrollJob: Job? = null

    override fun onServiceConnected() {
        runCatching {
            super.onServiceConnected()
            instance = this
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Zero work here so Android 15 never flags ZENITH Accessibility as "Not working"
    }

    override fun onInterrupt() {
        runCatching { stopAutoScrollFeed() }
    }

    override fun onDestroy() {
        runCatching {
            autoScrollJob?.cancel()
            autoScrollJob = null
            serviceScope.cancel()
            indexedBounds.clear()
            if (instance === this) instance = null
        }
        super.onDestroy()
    }

    private fun isSensitivePackage(pkg: String): Boolean {
        val low = pkg.lowercase()
        return SENSITIVE_PACKAGE_KEYWORDS.any { low.contains(it) }
    }

    /**
     * ALWAYS runs on Dispatchers.Main.immediate with mainHandler so Android 15 never crashes
     * AccessibilityService with a missing worker-thread Looper ("Not working" root-cause fix).
     */
    internal suspend fun dispatchGestureAwait(
        gesture: GestureDescription,
        timeoutMs: Long
    ): Pair<Boolean, String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false to "Touch gestures require Android 7+."
        }
        return withContext(Dispatchers.Main.immediate) {
            runCatching {
                val result = withTimeoutOrNull(timeoutMs) {
                    suspendCancellableCoroutine<Pair<Boolean, String>> { cont ->
                        val callback = object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                if (cont.isActive) cont.resume(true to "completed")
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                if (cont.isActive) cont.resume(false to "Gesture cancelled by system or touch.")
                            }
                        }
                        val dispatched = dispatchGesture(gesture, callback, mainHandler)
                        if (!dispatched && cont.isActive) {
                            cont.resume(false to "Android rejected gesture dispatch. Check Accessibility.")
                        }
                    }
                }
                result ?: (false to "Gesture timed out after ${timeoutMs}ms.")
            }.getOrElse { err ->
                false to "Gesture error: ${err.localizedMessage ?: "unknown"}"
            }
        }
    }

    /**
     * Compact Interactive-Controls-Only snapshot for multi-step chaining.
     * Excludes long chat paragraphs & video feed descriptions so the AI NEVER starts summarizing
     * Meta AI chats or YouTube feeds uninvited!
     */
    /**
     * Phase 1A multi-window snapshot collector (API 26-32 safe lifecycle; retains zero AccessibilityNodeInfo).
     */
    fun collectInteractiveWindowSnapshots(): List<RawWindowSnapshot> {
        val dm = resources.displayMetrics
        val isRtl = resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        return LocalPerceptionEngine.collectFromService(
            svc = this,
            screenW = dm.widthPixels.coerceAtLeast(1),
            screenH = dm.heightPixels.coerceAtLeast(1),
            isRtl = isRtl
        )
    }

    fun seeInteractiveControlsOnly(maxItems: Int = 36): String {
        return runCatching {
            val root = rootInActiveWindow ?: return ""
            val pkg = root.packageName?.toString().orEmpty()
            if (isSensitivePackage(pkg)) return ""

            indexedBounds.clear()
            val dm = resources.displayMetrics
            val screenW = dm.widthPixels.coerceAtLeast(1)
            val screenH = dm.heightPixels.coerceAtLeast(1)
            val density = dm.density.coerceAtLeast(1f)

            data class Ctrl(val label: String, val role: String, val rect: Rect, val priority: Int, val cy: Int, val cx: Int)
            val found = mutableListOf<Ctrl>()
            val seen = HashSet<String>()
            val rect = Rect()

            fun walk(node: AccessibilityNodeInfo?) {
                if (node == null || found.size >= 160) return
                if (node.isVisibleToUser && !node.isPassword) {
                    val text = node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val resHint = node.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ')?.trim().orEmpty()
                    val combined = "$text $desc $resHint".lowercase()
                    val cls = node.className?.toString()?.lowercase().orEmpty()
                    val isImg = cls.contains("imageview") || cls.contains("imagebutton")
                    val isBtn = cls.contains("button") || node.isClickable || node.isEditable

                    val isThreeDot = THREE_DOT_KEYWORDS.any { combined.contains(it) }
                    val isAction = ACTION_CONTROL_KEYWORDS.any { combined.contains(it) }

                    // Keep interactive controls, menus, input boxes, dialogs, short buttons (<= 44 chars). Skip chat/video prose!
                    val label = text.ifEmpty { desc.ifEmpty { resHint } }
                    val isShortControl = label.isNotEmpty() && label.length <= 44 && (isBtn || isImg || isThreeDot || isAction)
                    if (isShortControl || node.isEditable || isThreeDot) {
                        node.getBoundsInScreen(rect)
                        if (!rect.isEmpty && rect.width() > 6 && rect.height() > 6) {
                            val role = when {
                                node.isEditable -> "INPUT"
                                isThreeDot -> "3-DOT"
                                isAction -> "ACTION"
                                cls.contains("button") -> "BTN"
                                else -> "ITEM"
                            }
                            val prio = when (role) {
                                "INPUT" -> 100
                                "3-DOT" -> 99
                                "ACTION" -> 98
                                "BTN" -> 90
                                else -> if (rect.centerY() < screenH * 0.14f || rect.centerY() > screenH * 0.84f) 88 else 65
                            }
                            val key = "$role|${label.take(30)}@${rect.centerX() / 24},${rect.centerY() / 24}"
                            if (seen.add(key)) {
                                found.add(Ctrl(label.take(44), role, Rect(rect), prio, rect.centerY(), rect.centerX()))
                            }
                        }
                    }
                }
                for (i in 0 until node.childCount) walk(node.getChild(i))
            }

            walk(root)
            val top = found.sortedWith(compareByDescending<Ctrl> { it.priority }.thenBy { it.cy }).take(maxItems)
            if (top.isEmpty()) return ""

            val sb = StringBuilder()
            sb.append("[UI CONTROLS ONLY (app=$pkg) - FOR NEXT TOOL STEP ONLY, NEVER READ ALOUD TO USER]\n")
            top.forEachIndexed { idx, item ->
                val id = idx + 1
                indexedBounds[id] = item.rect
                sb.append("[").append(id).append("] ").append(item.label).append(" <").append(item.role).append(">  ")
                if ((idx + 1) % 3 == 0) sb.append("\n")
            }
            sb.toString().trim()
        }.getOrDefault("")
    }

    private suspend fun observeControlsAfterAction(settleMs: Long = 220L): String {
        delay(settleMs)
        val map = seeInteractiveControlsOnly(maxItems = 32)
        return if (map.isNotBlank()) "\n$map" else ""
    }

    fun startAutoScrollFeed(
        direction: String = "DOWN",
        intervalSeconds: Int = 5,
        maxScrolls: Int = 12
    ): AutomationActionResult {
        return runCatching {
            autoScrollJob?.cancel()
            val cleanDir = direction.trim().uppercase().let { if (it == "UP") "UP" else "DOWN" }
            val sec = intervalSeconds.coerceIn(2, 30)
            val total = maxScrolls.coerceIn(1, 30)

            autoScrollJob = serviceScope.launch {
                for (i in 1..total) {
                    if (!isActive) break
                    val sw = performRawSwipe(cleanDir)
                    if (!sw.success) break
                    if (i < total) delay(sec * 1000L)
                }
            }
            AutomationActionResult(true, message = "Auto-scroll started ($cleanDir every ${sec}s).")
        }.getOrElse {
            AutomationActionResult(false, message = "Could not start auto-scroll: ${it.localizedMessage}")
        }
    }

    fun stopAutoScrollFeed(): AutomationActionResult {
        val wasActive = autoScrollJob?.isActive == true
        autoScrollJob?.cancel()
        autoScrollJob = null
        return AutomationActionResult(true, message = if (wasActive) "Auto-scroll stopped." else "Not scrolling.")
    }

    fun executeGlobalAction(action: GlobalActionType): AutomationActionResult {
        return runCatching {
            autoScrollJob?.cancel()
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
            if (ok) AutomationActionResult(true, message = "Executed ${action.label}.")
            else AutomationActionResult(false, message = "Android rejected ${action.label}.")
        }.getOrElse {
            AutomationActionResult(false, message = "Global action failed: ${it.localizedMessage}")
        }
    }

    fun openPowerDialog(): AutomationActionResult {
        return runCatching {
            val ok = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            if (ok) AutomationActionResult(true, message = "Opened Power Menu.")
            else AutomationActionResult(false, message = "Could not open Power Menu.")
        }.getOrElse {
            AutomationActionResult(false, message = "Power menu failed: ${it.localizedMessage}")
        }
    }

    fun readVisibleScreenText(maxElements: Int = 120): List<String> {
        return runCatching {
            val root = rootInActiveWindow ?: return emptyList()
            val pkg = root.packageName?.toString().orEmpty()
            if (isSensitivePackage(pkg)) return listOf("[PRIVACY GUARD: Sensitive app $pkg]")
            val lines = mutableListOf<String>()
            collectText(root, lines, maxElements)
            lines.distinct()
        }.getOrDefault(emptyList())
    }

    fun seeScreenNumbered(maxItems: Int = 120): Pair<AutomationActionResult, JSONObject> {
        return runCatching {
            val root = rootInActiveWindow
                ?: return AutomationActionResult(false, message = "No active window available.") to JSONObject()

            val pkg = root.packageName?.toString().orEmpty()
            if (isSensitivePackage(pkg)) {
                indexedBounds.clear()
                return AutomationActionResult(false, message = "Privacy Guard blocked sensitive app ($pkg).") to JSONObject().put("appPackage", pkg)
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
                val cx: Int,
                val priority: Int
            )

            val allNodes = mutableListOf<UiNode>()
            val seenKeys = HashSet<String>()
            val rect = Rect()
            val walkCap = 460

            fun cleanResourceHint(resId: String?): String {
                if (resId.isNullOrBlank()) return ""
                return resId.substringAfterLast('/').replace('_', ' ').replace('-', ' ').trim()
            }

            fun classifyRoleAndPriority(
                node: AccessibilityNodeInfo,
                label: String,
                resHint: String,
                r: Rect,
                zone: String
            ): Pair<String, Int> {
                val combined = "$label $resHint".lowercase()
                val cls = node.className?.toString()?.lowercase().orEmpty()
                val isImg = cls.contains("imageview") || cls.contains("imagebutton")
                val wDp = r.width() / density
                val hDp = r.height() / density
                val isSquareSmall = wDp in 22f..96f && hDp in 22f..96f && kotlin.math.abs(wDp - hDp) <= 22f
                val onFarLeft = r.centerX() < (screenW * 0.22f)
                val onFarRight = r.centerX() > (screenW * 0.78f)
                val isBottomRight = r.centerX() > (screenW * 0.72f) && r.centerY() > (screenH * 0.65f)
                val isThreeDot = THREE_DOT_KEYWORDS.any { combined.contains(it) } ||
                    (combined.contains("menu") && (isImg || node.isClickable) && onFarRight)
                val isFabLike = (combined.contains("fab") || combined.contains("new chat") || combined.contains("new contact") ||
                    combined.contains("compose") || combined.contains("add")) &&
                    (isBottomRight || cls.contains("floatingactionbutton") || cls.contains("imagebutton"))

                return when {
                    node.isPassword -> "PASSWORD BOX" to 100
                    node.isEditable -> "INPUT BOX" to 100
                    isFabLike -> "FAB / ACTION BUTTON" to 100
                    isThreeDot -> "3-DOT MENU" to 99
                    ACTION_CONTROL_KEYWORDS.any { combined.contains(it) } -> "ACTION BUTTON" to 98
                    combined.contains("contact photo") || combined.contains("profile pic") || combined.contains("avatar") ||
                        combined.contains("profile photo") || (zone == "MAIN" && isImg && isSquareSmall && onFarLeft) -> "AVATAR/PROFILE-PIC" to 30
                    zone == "TOP" || zone == "BOTTOM" -> (if (isImg) "ICON" else if (cls.contains("button")) "BUTTON" else "BAR ITEM") to 92
                    cls.contains("button") -> "BUTTON" to 88
                    isImg -> "ICON" to 80
                    node.isClickable -> "ROW/TEXT" to 72
                    else -> "TEXT" to 55
                }
            }

            fun walk(node: AccessibilityNodeInfo?, parentLongClickable: Boolean) {
                if (node == null || allNodes.size >= walkCap) return
                val isLong = node.isLongClickable || parentLongClickable
                if (node.isVisibleToUser) {
                    val text = if (node.isPassword) "[PASSWORD]" else node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val resHint = cleanResourceHint(node.viewIdResourceName)
                    val cls = node.className?.toString()?.lowercase().orEmpty()
                    val isInteractiveIcon = (node.isClickable || cls.contains("imagebutton") || cls.contains("imageview") || cls.contains("floatingactionbutton")) && resHint.isNotEmpty()

                    val baseLabel = when {
                        text.isNotEmpty() && desc.isNotEmpty() && !desc.equals(text, ignoreCase = true) -> "$text ($desc)"
                        text.isNotEmpty() -> text
                        desc.isNotEmpty() -> desc
                        node.isEditable -> if (resHint.isNotEmpty()) "Input ($resHint)" else "Text Input Box"
                        isInteractiveIcon -> resHint
                        else -> ""
                    }

                    if (baseLabel.isNotEmpty()) {
                        node.getBoundsInScreen(rect)
                        if (!rect.isEmpty && rect.width() > 6 && rect.height() > 6) {
                            val cx = rect.centerX()
                            val cy = rect.centerY()
                            val zone = when {
                                cy < screenH * 0.13f -> "TOP"
                                cy > screenH * 0.85f -> "BOTTOM"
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
                                else -> if (cy > screenH * 0.68f && hPos == "right") "bottom-right" else hPos
                            }
                            val (role, priority) = classifyRoleAndPriority(node, baseLabel, resHint, rect, zone)
                            val label = if (role == "3-DOT MENU" && !baseLabel.lowercase().contains("3-dot")) "$baseLabel (3-dot)" else baseLabel

                            val useful = text.isNotEmpty() || desc.isNotEmpty() || node.isEditable || node.isClickable ||
                                role == "3-DOT MENU" || role == "AVATAR/PROFILE-PIC" || role == "FAB / ACTION BUTTON"
                            if (useful) {
                                val dedupKey = "$role|${label.take(48)}@${cx / 20},${cy / 20}"
                                if (seenKeys.add(dedupKey)) {
                                    val flagList = mutableListOf<String>()
                                    if (isLong && zone == "MAIN") flagList.add("hold")
                                    if (node.isSelected) flagList.add("SELECTED")
                                    allNodes.add(
                                        UiNode(zone, posTag, role, label.take(100),
                                            if (flagList.isEmpty()) "" else " | " + flagList.joinToString(","),
                                            Rect(rect), cy, cx, priority)
                                    )
                                }
                            }
                        }
                    }
                }
                for (i in 0 until node.childCount) {
                    if (allNodes.size >= walkCap) break
                    walk(node.getChild(i), isLong)
                }
            }

            walk(root, false)

            val selectedNodes = if (allNodes.size <= maxItems) allNodes
            else allNodes.sortedWith(compareByDescending<UiNode> { it.priority }.thenBy { it.cy }).take(maxItems)

            val rowTolerancePx = (28f * density).toInt().coerceAtLeast(36)
            val sb = StringBuilder()
            var nextId = 1

            fun appendGroupedZone(title: String, items: List<UiNode>) {
                if (items.isEmpty()) return
                sb.append("=== ").append(title).append(" ===\n")
                val sorted = items.sortedWith(compareBy({ it.cy }, { it.cx }))
                val rows = mutableListOf<MutableList<UiNode>>()
                for (item in sorted) {
                    val lastRow = rows.lastOrNull()
                    if (lastRow != null && kotlin.math.abs(item.cy - lastRow.first().cy) <= rowTolerancePx) lastRow.add(item)
                    else rows.add(mutableListOf(item))
                }
                rows.forEachIndexed { rIdx, row ->
                    row.sortBy { it.cx }
                    sb.append("  Row ").append(rIdx + 1).append(": ")
                    row.forEachIndexed { cIdx, item ->
                        val id = nextId++
                        indexedBounds[id] = item.rect
                        if (cIdx > 0) sb.append("  |  ")
                        sb.append("[").append(id).append("] ").append(item.label)
                            .append(" <").append(item.role).append(" | ").append(item.pos).append(item.flags).append(">")
                    }
                    sb.append("\n")
                }
            }

            sb.append("ACTIVE APP: ").append(pkg).append("\n")
            appendGroupedZone("TOP BAR", selectedNodes.filter { it.zone == "TOP" })
            appendGroupedZone("MAIN SCREEN", selectedNodes.filter { it.zone == "MAIN" })
            appendGroupedZone("BOTTOM / INPUT BAR", selectedNodes.filter { it.zone == "BOTTOM" })

            val total = nextId - 1
            val payload = JSONObject().apply {
                put("appPackage", pkg)
                put("elementCount", total)
                put("screenGraph", sb.toString().trimEnd())
            }
            AutomationActionResult(true, message = "Screen ready ($pkg): $total elements.") to payload
        }.getOrElse { err ->
            AutomationActionResult(false, message = "Screen read failed safely: ${err.localizedMessage}") to JSONObject()
        }
    }

    /**
     * Dynamic, live-UI-tree WhatsApp everyday workflows (ZERO hardcoded coordinates!).
     * Supports: delete_last_message, clear_chat, block_contact, view_profile_photo, open_new_contact.
     */
    suspend fun performWhatsAppWorkflow(
        action: String,
        target: String = "",
        choice: String = ""
    ): AutomationActionResult {
        autoScrollJob?.cancel()
        val act = action.trim().lowercase()
        val ch = choice.trim().lowercase()

        return when (act) {
            "delete_last_message" -> {
                val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
                val dm = resources.displayMetrics
                val screenW = dm.widthPixels
                val screenH = dm.heightPixels
                val msgRect = findLowestMessageBubbleRect(root, screenW, screenH, preferOutgoing = (ch.contains("every") || ch.contains("sab")))
                    ?: return AutomationActionResult(false, message = "Is screen par koi message bubble nahi mila. Pehle chat kholein.")

                // 1. Long-press message on Main thread
                val path = Path().apply { moveTo(msgRect.exactCenterX(), msgRect.exactCenterY()) }
                val hold = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, 850L))
                    .build()
                val (okHold, holdErr) = dispatchGestureAwait(hold, 2400L)
                if (!okHold) return AutomationActionResult(false, message = "Long-press fail hua: $holdErr")
                delay(380L)

                // 2. Tap Delete / Trash icon in TOP BAR
                val delTap = findAndTapTopIcon(listOf("delete", "trash", "remove", "حذف"))
                if (!delTap) return AutomationActionResult(false, message = "Message select ho gaya lekin upar Delete icon nahi mila.")
                delay(350L)

                // 3. Handle Delete dialog ("Delete for everyone" / "Delete for me")
                if (ch.contains("every") || ch.contains("sab") || ch.contains("both")) {
                    val tapped = findAndTapExactDialogOption(listOf("delete for everyone", "sab ke liye"))
                    return if (tapped) AutomationActionResult(true, message = "Message sab ki taraf se delete ho gaya sir.")
                    else AutomationActionResult(false, message = "Delete for everyone option available nahi hai (shayad purana ya incoming message hai).")
                } else if (ch.contains("me") || ch.contains("apni") || ch.contains("meri")) {
                    val tapped = findAndTapExactDialogOption(listOf("delete for me", "mere liye"))
                    return if (tapped) AutomationActionResult(true, message = "Message aapki taraf se delete ho gaya sir.")
                    else AutomationActionResult(false, message = "Delete for me button nahi mila.")
                } else {
                    return AutomationActionResult(true, message = "Delete options khul gaye hain — apni taraf se delete karoon ya sab ki taraf se?")
                }
            }

            "clear_chat" -> {
                if (!findAndTapTopIcon(listOf("more options", "overflow", "3-dot", "menu"))) {
                    return AutomationActionResult(false, message = "Chat ke upar 3-dot menu nahi mila. Pehle chat kholein.")
                }
                delay(320L)
                findAndTapExactDialogOption(listOf("more", "مزید"))
                delay(320L)
                if (!findAndTapExactDialogOption(listOf("clear chat", "چیٹ صاف"))) {
                    return AutomationActionResult(false, message = "Clear chat option nahi mila.")
                }
                delay(320L)
                if (ch == "confirm" || ch == "yes" || ch == "haan") {
                    val ok = findAndTapExactDialogOption(listOf("clear chat", "clear"))
                    AutomationActionResult(ok, message = if (ok) "Chat clear kar di sir." else "Confirm button nahi mila.")
                } else {
                    AutomationActionResult(true, message = "Clear chat dialog khul gaya — pakka clear kar doon?")
                }
            }

            "block_contact" -> {
                if (!findAndTapTopIcon(listOf("more options", "overflow", "3-dot", "menu"))) {
                    return AutomationActionResult(false, message = "Chat ke upar 3-dot menu nahi mila.")
                }
                delay(320L)
                findAndTapExactDialogOption(listOf("more", "مزید"))
                delay(320L)
                if (!findAndTapExactDialogOption(listOf("block", "بلاک"))) {
                    return AutomationActionResult(false, message = "Block option nahi mila.")
                }
                delay(320L)
                if (ch == "confirm" || ch == "yes" || ch == "haan") {
                    val ok = findAndTapExactDialogOption(listOf("block"))
                    AutomationActionResult(ok, message = if (ok) "Contact block kar diya sir." else "Block confirm button nahi mila.")
                } else {
                    AutomationActionResult(true, message = "Block dialog khul gaya — pakka block kar doon?")
                }
            }

            "view_profile_photo" -> {
                if (target.isNotBlank()) {
                    // On chat list: tap the contact's avatar directly
                    val av = findAndTapSmart(target, preferProfile = true)
                    if (av.success) return AutomationActionResult(true, message = "$target ki profile picture khol di sir.")
                }
                // Inside an open chat: tap top header contact name/title -> then tap profile photo
                val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
                val dm = resources.displayMetrics
                val headerRect = findTopHeaderTitleRect(root, dm.widthPixels, dm.heightPixels)
                    ?: return AutomationActionResult(false, message = "Chat ka header nahi mila.")
                performTapCoordinates(headerRect.exactCenterX(), headerRect.exactCenterY())
                delay(420L)
                val photoRect = findProfilePhotoRect(rootInActiveWindow, dm.widthPixels, dm.heightPixels)
                if (photoRect != null) {
                    performTapCoordinates(photoRect.exactCenterX(), photoRect.exactCenterY())
                    delay(250L)
                    AutomationActionResult(true, message = "Profile picture khol di sir.")
                } else {
                    AutomationActionResult(true, message = "Contact profile khul gayi sir.")
                }
            }

            "open_new_contact" -> {
                val fabTapped = findAndTapFab(listOf("new chat", "fab", "add", "compose"))
                if (fabTapped) delay(380L)
                val newContactTapped = findAndTapExactDialogOption(listOf("new contact", "نیا رابطہ", "नया संपर्क"))
                if (!newContactTapped) {
                    return AutomationActionResult(false, message = "New contact button nahi mila. WhatsApp home screen par aayein.")
                }
                delay(380L)
                val controls = seeInteractiveControlsOnly(24)
                AutomationActionResult(true, message = "New contact window khul gayi sir. Naam aur number batayein.\n$controls")
            }

            else -> AutomationActionResult(false, message = "Unknown WhatsApp action: $action")
        }
    }

    private fun findLowestMessageBubbleRect(root: AccessibilityNodeInfo, screenW: Int, screenH: Int, preferOutgoing: Boolean): Rect? {
        val r = Rect()
        val candidates = mutableListOf<Pair<Rect, Int>>()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            if (n.isVisibleToUser && !n.isEditable) {
                val txt = n.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty() && txt.length <= 400) {
                    n.getBoundsInScreen(r)
                    if (!r.isEmpty && r.centerY() in (screenH * 0.16f).toInt()..(screenH * 0.84f).toInt() && r.height() > 24 && r.width() > 40) {
                        val isRight = r.centerX() > (screenW * 0.48f)
                        val score = r.bottom + (if (preferOutgoing && isRight) 600 else 0)
                        candidates.add(Rect(r) to score)
                    }
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return candidates.maxByOrNull { it.second }?.first
    }

    private suspend fun findAndTapTopIcon(keywords: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        val screenH = resources.displayMetrics.heightPixels
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser) {
                val combined = "${n.text?.toString().orEmpty()} ${n.contentDescription?.toString().orEmpty()} ${n.viewIdResourceName.orEmpty()}".lowercase()
                if (keywords.any { combined.contains(it) }) {
                    n.getBoundsInScreen(r)
                    if (!r.isEmpty && r.centerY() < screenH * 0.18f) {
                        if (performTapCoordinates(r.exactCenterX(), r.exactCenterY()).success) return true
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return false
    }

    private suspend fun findAndTapFab(keywords: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        val dm = resources.displayMetrics
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser) {
                val combined = "${n.text?.toString().orEmpty()} ${n.contentDescription?.toString().orEmpty()} ${n.viewIdResourceName.orEmpty()}".lowercase()
                if (keywords.any { combined.contains(it) }) {
                    n.getBoundsInScreen(r)
                    if (!r.isEmpty && r.centerX() > dm.widthPixels * 0.65f && r.centerY() > dm.heightPixels * 0.60f) {
                        if (performTapCoordinates(r.exactCenterX(), r.exactCenterY()).success) return true
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return false
    }

    private suspend fun findAndTapExactDialogOption(keywords: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser && !n.isEditable) {
                val text = n.text?.toString()?.trim()?.lowercase().orEmpty()
                val desc = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                if (keywords.any { text == it || desc == it || text.contains(it) }) {
                    n.getBoundsInScreen(r)
                    if (!r.isEmpty && r.width() > 20 && r.height() > 16) {
                        if (performTapCoordinates(r.exactCenterX(), r.exactCenterY()).success) return true
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return false
    }

    private fun findTopHeaderTitleRect(root: AccessibilityNodeInfo, screenW: Int, screenH: Int): Rect? {
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser && !n.isEditable) {
                val txt = n.text?.toString()?.trim().orEmpty()
                if (txt.length in 2..40) {
                    n.getBoundsInScreen(r)
                    if (!r.isEmpty && r.centerY() < screenH * 0.14f && r.centerX() in (screenW * 0.15f).toInt()..(screenW * 0.70f).toInt()) {
                        return Rect(r)
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun findProfilePhotoRect(root: AccessibilityNodeInfo?, screenW: Int, screenH: Int): Rect? {
        if (root == null) return null
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser) {
                val cls = n.className?.toString()?.lowercase().orEmpty()
                val combined = "${n.contentDescription?.toString().orEmpty()} ${n.viewIdResourceName.orEmpty()}".lowercase()
                if (cls.contains("imageview") || combined.contains("photo") || combined.contains("avatar") || combined.contains("profile")) {
                    n.getBoundsInScreen(r)
                    if (!r.isEmpty && r.width() > screenW * 0.20f && r.centerY() in (screenH * 0.08f).toInt()..(screenH * 0.45f).toInt()) {
                        return Rect(r)
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    suspend fun tapElementById(id: Int): AutomationActionResult {
        autoScrollJob?.cancel()
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call see_screen first.")
        val res = performTapCoordinates(rect.exactCenterX(), rect.exactCenterY())
        if (!res.success) return res
        val updated = observeControlsAfterAction(settleMs = 220L)
        return AutomationActionResult(true, message = "Tapped [$id].$updated")
    }

    suspend fun longPressElementById(id: Int, durationMs: Long = 820L): AutomationActionResult {
        autoScrollJob?.cancel()
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call see_screen first.")
        val hold = durationMs.coerceIn(600L, 2500L)
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, hold))
            .build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = hold + 1600L)
        if (!ok) {
            return AutomationActionResult(false, requiresPermission = detail.contains("Accessibility"), message = "Long-press failed: $detail")
        }
        val updated = observeControlsAfterAction(settleMs = 320L)
        return AutomationActionResult(
            true,
            message = "Selected [$id] via long-press (NOT deleted yet — tap Delete/Copy/Forward/3-dot from controls below).$updated"
        )
    }

    suspend fun doubleTapElementById(id: Int): AutomationActionResult {
        autoScrollJob?.cancel()
        val rect = indexedBounds[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call see_screen first.")
        val p1 = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val p2 = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 45L))
            .addStroke(GestureDescription.StrokeDescription(p2, 130L, 45L))
            .build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 1500L)
        if (!ok) return AutomationActionResult(false, message = "Double-tap failed: $detail")
        val updated = observeControlsAfterAction(settleMs = 200L)
        return AutomationActionResult(true, message = "Double-tapped [$id].$updated")
    }

    suspend fun swipeElementById(id: Int, direction: String): AutomationActionResult {
        autoScrollJob?.cancel()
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
        val path = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 240L)).build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 1600L)
        if (!ok) return AutomationActionResult(false, message = "Swipe failed: $detail")
        val updated = observeControlsAfterAction(settleMs = 220L)
        return AutomationActionResult(true, message = "Swiped [$id] $direction.$updated")
    }

    suspend fun dragBetweenElementIds(fromId: Int, toId: Int): AutomationActionResult {
        autoScrollJob?.cancel()
        val rFrom = indexedBounds[fromId] ?: return AutomationActionResult(false, message = "Source [$fromId] not found.")
        val rTo = indexedBounds[toId] ?: return AutomationActionResult(false, message = "Target [$toId] not found.")
        val path = Path().apply { moveTo(rFrom.exactCenterX(), rFrom.exactCenterY()); lineTo(rTo.exactCenterX(), rTo.exactCenterY()) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 420L)).build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 2000L)
        return if (ok) AutomationActionResult(true, message = "Dragged [$fromId] to [$toId].")
        else AutomationActionResult(false, message = "Drag failed: $detail")
    }

    suspend fun typeIntoElementById(id: Int, text: String, submit: Boolean = false): AutomationActionResult {
        autoScrollJob?.cancel()
        return runCatching {
            val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
            if (isSensitivePackage(root.packageName?.toString().orEmpty())) {
                return AutomationActionResult(false, message = "Privacy Guard blocked sensitive app.")
            }
            val targetRect = indexedBounds[id]
                ?: return AutomationActionResult(false, message = "Element [$id] not found. Call see_screen first.")

            var targetNode = findEditableNearRect(root, targetRect)
            if (targetNode == null) {
                val tap = performTapCoordinates(targetRect.exactCenterX(), targetRect.exactCenterY())
                if (!tap.success) return tap
                delay(200L)
                val freshRoot = rootInActiveWindow ?: return AutomationActionResult(false, message = "Window lost.")
                targetNode = freshRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditableNode(freshRoot)
            }
            if (targetNode == null) return AutomationActionResult(false, message = "No editable box at [$id].")

            targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            if (!targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                return AutomationActionResult(false, message = "Could not set text in [$id].")
            }

            delay(140L)
            if (!submit) return AutomationActionResult(true, message = "Typed \"$text\" (not sent).")
            val (sent, msg) = submitActiveFieldVerified(targetNode, text)
            AutomationActionResult(sent, message = msg)
        }.getOrElse {
            AutomationActionResult(false, message = "Typing failed: ${it.localizedMessage}")
        }
    }

    fun clearFocusedText(): AutomationActionResult {
        return runCatching {
            val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
            val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findFirstEditableNode(root)
                ?: return AutomationActionResult(false, message = "No input box found.")
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "") }
            if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) AutomationActionResult(true, message = "Cleared input box.")
            else AutomationActionResult(false, message = "Could not clear input box.")
        }.getOrElse { AutomationActionResult(false, message = "Clear failed: ${it.localizedMessage}") }
    }

    fun inspectActiveScreen(maxElements: Int = 120): Pair<AutomationActionResult, JSONArray> {
        return runCatching {
            val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.") to JSONArray()
            val pkg = root.packageName?.toString().orEmpty()
            if (isSensitivePackage(pkg)) return AutomationActionResult(false, message = "Privacy Guard blocked ($pkg).") to JSONArray()
            val arr = JSONArray()
            val rect = Rect()
            collectInteractiveNodes(root, arr, rect, maxElements)
            AutomationActionResult(true, message = "Inspected ($pkg): ${arr.length()} elements.") to arr
        }.getOrElse { AutomationActionResult(false, message = "Inspect failed.") to JSONArray() }
    }

    private suspend fun performRawSwipe(direction: String): AutomationActionResult {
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
        val path = Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 210L)).build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 1500L)
        return if (ok) AutomationActionResult(true, message = "Swiped $direction.")
        else AutomationActionResult(false, requiresPermission = detail.contains("Accessibility"), message = "Swipe failed: $detail")
    }

    suspend fun performSwipe(direction: String): AutomationActionResult {
        autoScrollJob?.cancel()
        return performRawSwipe(direction)
    }

    suspend fun performTapCoordinates(x: Float, y: Float): AutomationActionResult {
        val dm = resources.displayMetrics
        val safeX = x.coerceIn(1f, (dm.widthPixels - 1).toFloat())
        val safeY = y.coerceIn(1f, (dm.heightPixels - 1).toFloat())
        val path = Path().apply { moveTo(safeX, safeY) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 45L)).build()
        val (ok, detail) = dispatchGestureAwait(gesture, timeoutMs = 1400L)
        return if (ok) AutomationActionResult(true, message = "Tapped at (${safeX.toInt()}, ${safeY.toInt()}).")
        else AutomationActionResult(false, requiresPermission = detail.contains("Accessibility"), message = "Tap failed: $detail")
    }

    suspend fun findAndTapSmart(query: String, preferProfile: Boolean = false): AutomationActionResult {
        autoScrollJob?.cancel()
        return runCatching {
            val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
            if (isSensitivePackage(root.packageName?.toString().orEmpty())) {
                return AutomationActionResult(false, message = "Privacy Guard blocked sensitive app.")
            }
            val rawQuery = query.trim()
            if (rawQuery.isEmpty()) return AutomationActionResult(false, message = "Target name cannot be empty.")

            val dm = resources.displayMetrics
            val screenW = dm.widthPixels.coerceAtLeast(1)
            val screenH = dm.heightPixels.coerceAtLeast(1)
            val density = dm.density.coerceAtLeast(1f)
            val qLow = rawQuery.lowercase()
            val normQuery = normalizePhonetic(rawQuery)
            val wantsSearch = qLow.contains("search")
            val wantsThreeDot = qLow.contains("3 dot") || qLow.contains("3-dot") || qLow.contains("three dot") ||
                qLow.contains("more option") || qLow.contains("action menu") || qLow.contains("overflow") || qLow == "dots"

            data class Candidate(val label: String, val rect: Rect, val score: Double, val isMainRow: Boolean)
            val candidates = mutableListOf<Candidate>()
            val rect = Rect()

            fun walk(node: AccessibilityNodeInfo?) {
                if (node == null) return
                if (node.isVisibleToUser && !node.isPassword) {
                    val text = node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val resHint = node.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ')?.trim().orEmpty()
                    val label = text.ifEmpty { desc.ifEmpty { resHint } }
                    if (label.isNotEmpty() && label.length <= 140) {
                        node.getBoundsInScreen(rect)
                        if (!rect.isEmpty && rect.width() > 6 && rect.height() > 6) {
                            val cls = node.className?.toString()?.lowercase().orEmpty()
                            val isImg = cls.contains("imageview") || cls.contains("imagebutton")
                            val wDp = rect.width() / density
                            val hDp = rect.height() / density
                            val isSmallSquare = wDp in 22f..98f && hDp in 22f..98f && kotlin.math.abs(wDp - hDp) <= 22f
                            val isFarLeft = rect.centerX() < (screenW * 0.24f)
                            val lowerAll = "$label $resHint".lowercase()
                            val isAvatar = lowerAll.contains("profile") || lowerAll.contains("avatar") ||
                                lowerAll.contains("contact photo") || (isImg && isSmallSquare && isFarLeft)
                            val isVoiceMic = lowerAll.contains("voice search") || lowerAll.contains("search with your voice")

                            if (wantsSearch && isVoiceMic) return

                            var score = if (wantsThreeDot && THREE_DOT_KEYWORDS.any { lowerAll.contains(it) }) {
                                if (rect.centerY() > screenH * 0.14f) 0.96 else 0.88
                            } else {
                                phoneticMatchScore(rawQuery, normQuery, label)
                            }

                            if (score >= 0.48) {
                                if (isAvatar && !preferProfile) score -= 0.65
                                else if (isAvatar && preferProfile) score += 0.25
                                else if (!wantsSearch && !wantsThreeDot && (node.isEditable || lowerAll.contains("ask ") || lowerAll.contains("search"))) {
                                    score -= 0.28
                                } else if (!isImg && rect.centerX() >= screenW * 0.22f) {
                                    score += 0.12
                                }
                                if (score >= 0.48) {
                                    val inMain = rect.centerY() > screenH * 0.16f && rect.centerY() < screenH * 0.85f && !node.isEditable
                                    candidates.add(Candidate(label, Rect(rect), score, inMain))
                                }
                            }
                        }
                    }
                }
                for (i in 0 until node.childCount) walk(node.getChild(i))
            }

            walk(root)
            if (candidates.isEmpty()) {
                return AutomationActionResult(false, message = "Screen par \"$rawQuery\" nahi mila.")
            }

            val sorted = candidates.sortedByDescending { it.score }
            val distinctTop = mutableListOf<Candidate>()
            for (cand in sorted) {
                val sameRow = distinctTop.any { kotlin.math.abs(it.rect.centerY() - cand.rect.centerY()) < (42f * density) }
                if (!sameRow) distinctTop.add(cand)
                if (distinctTop.size >= 4) break
            }

            val best = distinctTop.first()

            // Medium-confidence phonetic match (0.48..0.67) -> ask 1 short confirmation!
            if (!wantsSearch && !wantsThreeDot && best.score < 0.68) {
                return AutomationActionResult(false, message = "CONFIRM_MATCH: Kya aap \"${best.label}\" bol rahe hain?")
            }

            // Ambiguous close-tie check
            if (!wantsSearch && !wantsThreeDot && distinctTop.size >= 2) {
                val c2 = distinctTop[1]
                val differentLabels = !best.label.equals(c2.label, ignoreCase = true)
                if (best.isMainRow && c2.isMainRow && differentLabels && c2.score >= 0.72 && (best.score - c2.score) < 0.09) {
                    val options = distinctTop.take(2).joinToString(" ya ") { "\"${it.label}\"" }
                    return AutomationActionResult(false, message = "AMBIGUOUS: $options mein se kaunsa kholoon?")
                }
            }

            val tapRes = performTapCoordinates(best.rect.exactCenterX(), best.rect.exactCenterY())
            if (tapRes.success) {
                val controls = observeControlsAfterAction(settleMs = 240L)
                AutomationActionResult(true, message = "Opened \"${best.label}\".$controls")
            } else {
                AutomationActionResult(false, message = "Tap fail hua: ${tapRes.message}")
            }
        }.getOrElse {
            AutomationActionResult(false, message = "Tap failed safely: ${it.localizedMessage}")
        }
    }

    suspend fun scrollUntilFound(
        target: String,
        direction: String = "DOWN",
        maxSwipes: Int = 5,
        tapWhenFound: Boolean = true
    ): AutomationActionResult {
        autoScrollJob?.cancel()
        val clean = target.trim()
        if (clean.isEmpty()) return AutomationActionResult(false, message = "Target cannot be empty.")
        val limit = maxSwipes.coerceIn(1, 10)
        val normTarget = normalizePhonetic(clean)

        for (attempt in 0..limit) {
            if (tapWhenFound) {
                val tap = findAndTapSmart(clean, preferProfile = false)
                if (tap.success || tap.message.startsWith("AMBIGUOUS:") || tap.message.startsWith("CONFIRM_MATCH:")) return tap
            } else {
                val lines = readVisibleScreenText(120)
                val match = lines.firstOrNull { phoneticMatchScore(clean, normTarget, it) >= 0.65 }
                if (match != null) return AutomationActionResult(true, message = "Found \"$match\".")
            }
            if (attempt < limit) {
                val sw = performRawSwipe(direction)
                if (!sw.success) return sw
                delay(240L)
            }
        }
        return AutomationActionResult(false, message = "$limit scrolls ke baad \"$clean\" nahi mila.")
    }

    suspend fun clickElementByText(query: String): AutomationActionResult = findAndTapSmart(query, preferProfile = false)

    suspend fun scrollScreen(forward: Boolean = true): AutomationActionResult = performSwipe(if (forward) "DOWN" else "UP")

    suspend fun typeTextSmart(text: String, submit: Boolean = false): AutomationActionResult {
        autoScrollJob?.cancel()
        return runCatching {
            val root = rootInActiveWindow ?: return AutomationActionResult(false, message = "No active window.")
            if (isSensitivePackage(root.packageName?.toString().orEmpty())) {
                return AutomationActionResult(false, message = "Privacy Guard blocked sensitive app.")
            }
            val targetInput = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findFirstEditableNode(root)
                ?: return AutomationActionResult(false, message = "Screen par koi text input box nahi mila.")

            targetInput.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            targetInput.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            if (!targetInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                return AutomationActionResult(false, message = "Text set nahi ho saka.")
            }
            delay(150L)
            if (!submit) return AutomationActionResult(true, message = "Type kar diya (send nahi kiya).")

            val (sent, msg) = submitActiveFieldVerified(targetInput, text)
            AutomationActionResult(sent, message = msg)
        }.getOrElse {
            AutomationActionResult(false, message = "Typing failed: ${it.localizedMessage}")
        }
    }

    private suspend fun submitActiveFieldVerified(
        inputNode: AccessibilityNodeInfo,
        typedText: String
    ): Pair<Boolean, String> {
        val inputRect = Rect()
        runCatching { inputNode.getBoundsInScreen(inputRect) }

        val sendBtn = rootInActiveWindow?.let { findExplicitSendButton(it) }
        if (sendBtn != null) {
            val r = Rect()
            sendBtn.getBoundsInScreen(r)
            var ok = false
            if (!r.isEmpty) ok = performTapCoordinates(r.exactCenterX(), r.exactCenterY()).success
            if (!ok) {
                var c: AccessibilityNodeInfo? = sendBtn
                while (c != null && !c.isClickable) c = c.parent
                ok = c?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            if (ok) {
                delay(200L)
                return true to "Send kar diya."
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val imeOk = runCatching {
                inputNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }.getOrDefault(false)
            if (imeOk) {
                delay(300L)
                if (didSubmitTakeEffect(inputNode, typedText)) return true to "Submit ho gaya."
            }
        }

        val kbActionRect = findKeyboardSubmitKeyRect()
        if (kbActionRect != null) {
            if (performTapCoordinates(kbActionRect.exactCenterX(), kbActionRect.exactCenterY()).success) {
                delay(320L)
                if (didSubmitTakeEffect(inputNode, typedText)) return true to "Search submit ho gaya."
            }
        }

        val suggestionRect = rootInActiveWindow?.let { findMatchingSuggestionRect(it, inputRect, typedText) }
        if (suggestionRect != null) {
            if (performTapCoordinates(suggestionRect.exactCenterX(), suggestionRect.exactCenterY()).success) {
                delay(320L)
                return true to "Search kar diya."
            }
        }

        return false to "Text likh diya lekin Send/Search button nahi mila."
    }

    private fun didSubmitTakeEffect(inputNode: AccessibilityNodeInfo, typedText: String): Boolean {
        val refreshed = runCatching { inputNode.refresh() }.getOrDefault(false)
        if (!refreshed) return true
        if (!inputNode.isVisibleToUser || !inputNode.isFocused) return true
        val curText = inputNode.text?.toString()?.trim().orEmpty()
        return curText.isEmpty() && typedText.isNotBlank()
    }

    private fun findExplicitSendButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser && !n.isEditable) {
                val text = n.text?.toString()?.trim()?.lowercase().orEmpty()
                val desc = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                val resId = n.viewIdResourceName?.substringAfterLast('/')?.lowercase().orEmpty()
                val combined = "$text $desc $resId"
                val isExcluded = combined.contains("voice") || combined.contains("mic") ||
                    combined.contains("clear") || combined.contains("close") || combined.contains("back")
                if (!isExcluded) {
                    val isSendLabel = EXPLICIT_SEND_LABELS.any { text == it || desc == it }
                    val isSendRes = resId == "send" || resId.contains("send_btn") || resId.contains("send_button") || resId == "search_go_btn"
                    if ((isSendLabel || isSendRes) && (n.isClickable || n.parent?.isClickable == true)) return n
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun findKeyboardSubmitKeyRect(): Rect? {
        return runCatching {
            val imeWin = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return@runCatching null
            val kbRoot = imeWin.root ?: return@runCatching null
            val r = Rect()
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(kbRoot)
            var bestRect: Rect? = null
            while (queue.isNotEmpty()) {
                val n = queue.removeFirst()
                if (n.isVisibleToUser) {
                    val text = n.text?.toString()?.trim()?.lowercase().orEmpty()
                    val desc = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                    val isActionKey = KB_SUBMIT_LABELS.any { text == it || desc == it || desc.startsWith("$it ") }
                    if (isActionKey && !desc.contains("voice") && !desc.contains("emoji") && !desc.contains("delete")) {
                        n.getBoundsInScreen(r)
                        if (!r.isEmpty && r.width() > 20 && r.height() > 20) {
                            if (bestRect == null || (r.centerY() >= bestRect.centerY() && r.centerX() >= bestRect.centerX())) {
                                bestRect = Rect(r)
                            }
                        }
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
            }
            bestRect
        }.getOrNull()
    }

    private fun findMatchingSuggestionRect(root: AccessibilityNodeInfo, inputRect: Rect, typedText: String): Rect? {
        val normTyped = normalizePhonetic(typedText)
        if (normTyped.length < 2) return null
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var best: Pair<Double, Rect>? = null
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser && !n.isEditable) {
                val label = n.text?.toString()?.trim().orEmpty()
                if (label.length in 2..120) {
                    n.getBoundsInScreen(r)
                    if (!r.isEmpty && r.top >= (inputRect.bottom - 10) && r.height() > 16) {
                        val score = phoneticMatchScore(typedText, normTyped, label)
                        if (score >= 0.82 && (best == null || score > best.first || (score == best.first && r.top < best.second.top))) {
                            best = score to Rect(r)
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return best?.second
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
        for (i in 0 until node.childCount) findFirstEditableNode(node.getChild(i))?.let { return it }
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
        private val EXPLICIT_SEND_LABELS = setOf("send", "submit", "بھیجیں", "भेजें")
        private val KB_SUBMIT_LABELS = setOf("search", "go", "done", "enter", "send", "next", "تلاش", "खोजें")
        private val THREE_DOT_KEYWORDS = listOf(
            "action menu", "more options", "more actions", "overflow", "three dot", "3 dot", "3-dot", "video options", "menu anchor"
        )
        private val ACTION_CONTROL_KEYWORDS = listOf(
            "delete", "trash", "clear chat", "block", "save", "confirm", "cancel", "send", "search", "new contact", "new chat", "settings", "forward", "reply", "copy", "edit"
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
