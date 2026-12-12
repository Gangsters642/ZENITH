package com.zenith.assistant.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * ONE Universal Android Automation Tool Engine (`android_agent`).
 * Works dynamically across ANY app (WhatsApp chats/messages/delete/status, YouTube, Settings,
 * Gallery, Chrome, Contacts, Instagram, etc.) with ZERO app-specific hardcoding.
 *
 * Uses Hybrid Native AccessibilityNodeInfo (ACTION_CLICK / ACTION_LONG_CLICK on exact clickable
 * item ancestor) + Main-Thread GestureDescription fallback for 100% Android 15 reliability.
 */
object UniversalAndroidAgent {

    private data class IndexedElement(
        val id: Int,
        val label: String,
        val role: String,
        val rect: Rect,
        val isEditable: Boolean,
        val isAvatar: Boolean
    )

    private val indexedElements = ConcurrentHashMap<Int, IndexedElement>()

    private val EXPLICIT_SEND_LABELS = setOf("send", "submit", "post", "publish", "بھیجیں", "भेजें")
    private val KB_SUBMIT_LABELS = setOf("search", "go", "done", "enter", "send", "next", "تلاش", "खोजें")
    private val THREE_DOT_KEYWORDS = listOf(
        "action menu", "more options", "more actions", "overflow", "three dot", "3 dot", "3-dot", "video options", "menu anchor"
    )
    private val SENSITIVE_PACKAGE_KEYWORDS = listOf(
        "1password", "bitwarden", "keepass", "lastpass", "dashlane",
        "authenticator", "easypaisa", "jazzcash", "sadapay", "nayapay",
        "hblmobile", "meezanbank", "ubldigital", "alfalah", "paytm", "phonepe",
        "google.android.apps.walletnfcrel"
    )

    private fun isSensitive(pkg: String): Boolean {
        val low = pkg.lowercase()
        return SENSITIVE_PACKAGE_KEYWORDS.any { low.contains(it) }
    }

    suspend fun execute(
        appContext: Context,
        action: String,
        target: String = "",
        id: Int = -1,
        text: String = "",
        submit: Boolean = false,
        direction: String = "DOWN",
        seconds: Int = 2,
        maxSwipes: Int = 5
    ): AutomationActionResult {
        val act = action.trim().lowercase()

        // Actions that don't strictly require Accessibility to start
        if (act == "open_app") return openAppAndObserve(appContext, target)
        if (act == "open_url") return openUrlAndObserve(appContext, target)

        val svc = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(
                false,
                requiresPermission = true,
                message = "Sir ji, ZENITH Accessibility Service ON kar dein."
            )

        val currentPkg = svc.rootInActiveWindow?.packageName?.toString().orEmpty()
        if (isSensitive(currentPkg) && act !in setOf("back", "home", "recents", "lock_screen", "power_menu")) {
            return AutomationActionResult(false, message = "Privacy Guard: Sensitive financial/password app ($currentPkg) blocked.")
        }

        return when (act) {
            "observe" -> {
                val map = buildUniversalScreenMap(svc)
                if (map.isBlank()) AutomationActionResult(false, message = "Active screen read nahi ho saki.")
                else AutomationActionResult(true, message = "Live screen observed.\n$map")
            }

            "tap" -> {
                if (id > 0) tapById(svc, id)
                else if (target.isNotBlank()) tapByText(svc, target)
                else AutomationActionResult(false, message = "Provide either id or target for tap.")
            }

            "tap_text" -> tapByText(svc, target)

            "long_press" -> {
                if (id > 0) longPressById(svc, id)
                else if (target.isNotBlank()) longPressByText(svc, target)
                else AutomationActionResult(false, message = "Provide either id or target for long_press.")
            }

            "type" -> typeUniversal(svc, id, text, submit)

            "scroll" -> {
                val ok = performUniversalScroll(svc, direction)
                if (!ok.success) ok
                else {
                    delay(320L)
                    AutomationActionResult(true, message = "Scrolled $direction.\n${buildUniversalScreenMap(svc)}")
                }
            }

            "find_scroll" -> findScrollUniversal(svc, target, direction, maxSwipes.coerceIn(1, 10))

            "swipe_item" -> swipeElementUniversal(svc, id, direction)

            "back" -> {
                val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                delay(320L)
                AutomationActionResult(ok, message = if (ok) "Pressed Back.\n${buildUniversalScreenMap(svc)}" else "Back failed.")
            }

            "home" -> {
                val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                AutomationActionResult(ok, message = if (ok) "Returned to Home screen." else "Home failed.")
            }

            "recents" -> {
                val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                delay(320L)
                AutomationActionResult(ok, message = if (ok) "Opened Recents.\n${buildUniversalScreenMap(svc)}" else "Recents failed.")
            }

            "lock_screen" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                    AutomationActionResult(ok, message = if (ok) "Screen locked." else "Lock failed.")
                } else AutomationActionResult(false, message = "Lock screen requires Android 9+.")
            }

            "power_menu" -> svc.openPowerDialog()

            "wait" -> {
                val sec = seconds.coerceIn(1, 5)
                delay(sec * 1000L)
                AutomationActionResult(true, message = "Waited ${sec}s.\n${buildUniversalScreenMap(svc)}")
            }

            else -> AutomationActionResult(
                false,
                message = "Unknown android_agent action '$action'. Use: observe, open_app, tap, tap_text, long_press, type, scroll, find_scroll, swipe_item, back, home, recents, open_url, wait."
            )
        }
    }

    private suspend fun openAppAndObserve(appContext: Context, query: String): AutomationActionResult {
        val clean = query.trim()
        if (clean.isEmpty()) return AutomationActionResult(false, message = "App name is required.")

        val pm = appContext.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = runCatching { pm.queryIntentActivities(mainIntent, 0) }.getOrDefault(emptyList())
        val normQuery = ZenithAccessibilityService.normalizePhonetic(clean)

        val match = apps.maxByOrNull { ri ->
            val label = ri.loadLabel(pm)?.toString().orEmpty()
            val pkg = ri.activityInfo.packageName.orEmpty()
            maxOf(
                ZenithAccessibilityService.phoneticMatchScore(clean, normQuery, label),
                if (pkg.contains(clean, ignoreCase = true)) 0.85 else 0.0
            )
        }?.takeIf { ri ->
            val label = ri.loadLabel(pm)?.toString().orEmpty()
            val pkg = ri.activityInfo.packageName.orEmpty()
            maxOf(
                ZenithAccessibilityService.phoneticMatchScore(clean, normQuery, label),
                if (pkg.contains(clean, ignoreCase = true)) 0.85 else 0.0
            ) >= 0.65
        } ?: return AutomationActionResult(false, message = "App \"$clean\" phone mein install nahi mili.")

        val targetPkg = match.activityInfo.packageName
        val label = match.loadLabel(pm)?.toString().orEmpty().ifBlank { clean }
        val launch = pm.getLaunchIntentForPackage(targetPkg)
            ?: return AutomationActionResult(false, message = "\"$label\" launch nahi ho saki.")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

        val started = runCatching {
            appContext.startActivity(launch)
            true
        }.getOrDefault(false)
        if (!started) return AutomationActionResult(false, message = "\"$label\" open karne mein error aaya.")

        // Smart poll up to 1.8s until the target app is actually rendered in foreground
        val svc = ZenithAccessibilityService.instance
        if (svc != null) {
            var waited = 0L
            while (waited < 1800L) {
                delay(250L)
                waited += 250L
                val fgPkg = svc.rootInActiveWindow?.packageName?.toString().orEmpty()
                if (fgPkg == targetPkg) {
                    delay(280L) // Let inner UI rows finish inflating
                    break
                }
            }
            val map = buildUniversalScreenMap(svc)
            return AutomationActionResult(true, message = "Opened $label ($targetPkg).\n$map")
        }
        return AutomationActionResult(true, message = "Opened $label ($targetPkg). (Accessibility OFF, so screen cannot be read yet.)")
    }

    private suspend fun openUrlAndObserve(appContext: Context, rawUrl: String): AutomationActionResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return AutomationActionResult(false, message = "URL is required.")
        val url = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
        val ok = runCatching {
            appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        if (!ok) return AutomationActionResult(false, message = "Could not open URL: $url")
        delay(1000L)
        val map = ZenithAccessibilityService.instance?.let { buildUniversalScreenMap(it) }.orEmpty()
        return AutomationActionResult(true, message = "Opened $url.\n$map")
    }

    /**
     * Builds a crystal-clear, numbered, parent-clickable-aware UI map of the current app.
     * Captures WhatsApp chat names, Status/Updates tabs, Gallery thumbnails, 3-dot menus,
     * FAB buttons, dialog options, and Input boxes cleanly without dumping long chat prose.
     */
    fun buildUniversalScreenMap(svc: ZenithAccessibilityService, maxItems: Int = 78): String {
        return runCatching {
            val root = svc.rootInActiveWindow ?: return ""
            val pkg = root.packageName?.toString().orEmpty()
            if (isSensitive(pkg)) return "[PRIVACY GUARD: Sensitive app $pkg]"

            indexedElements.clear()
            val dm = svc.resources.displayMetrics
            val screenW = dm.widthPixels.coerceAtLeast(1)
            val screenH = dm.heightPixels.coerceAtLeast(1)
            val density = dm.density.coerceAtLeast(1f)

            data class CandidateNode(
                val zone: String,
                val pos: String,
                val role: String,
                val label: String,
                val rect: Rect,
                val priority: Int,
                val isEditable: Boolean,
                val isAvatar: Boolean
            )

            val collected = mutableListOf<CandidateNode>()
            val seen = HashSet<String>()
            val rect = Rect()

            fun walk(node: AccessibilityNodeInfo?, inheritedClickable: Boolean, inheritedLongClickable: Boolean) {
                if (node == null || collected.size >= 450) return

                var curClickable = inheritedClickable
                var curLong = inheritedLongClickable

                if (node.isVisibleToUser) {
                    node.getBoundsInScreen(rect)
                    val isItemSized = !rect.isEmpty && rect.height() < (screenH * 0.55f)
                    if (isItemSized && node.isClickable) curClickable = true
                    if (isItemSized && node.isLongClickable) curLong = true

                    val text = if (node.isPassword) "[PASSWORD]" else node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val resHint = node.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ')?.replace('-', ' ')?.trim().orEmpty()
                    val cls = node.className?.toString()?.lowercase().orEmpty()
                    val isImg = cls.contains("imageview") || cls.contains("imagebutton")
                    val isFabCls = cls.contains("floatingactionbutton")

                    val rawLabel = when {
                        text.isNotEmpty() -> text
                        desc.isNotEmpty() -> desc
                        node.isEditable -> if (resHint.isNotEmpty()) "Input ($resHint)" else "Text Input"
                        (curClickable || isImg || isFabCls) && resHint.isNotEmpty() -> resHint
                        else -> ""
                    }

                    if (rawLabel.isNotEmpty() && !rect.isEmpty && rect.width() > 6 && rect.height() > 6) {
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
                        val combined = "$rawLabel $desc $resHint".lowercase()
                        val wDp = rect.width() / density
                        val hDp = rect.height() / density
                        val isSmallSquare = wDp in 22f..96f && hDp in 22f..96f && kotlin.math.abs(wDp - hDp) <= 22f
                        val isAvatar = combined.contains("contact photo") || combined.contains("profile pic") ||
                            combined.contains("avatar") || combined.contains("profile photo") ||
                            (zone == "MAIN" && isImg && isSmallSquare && cx < screenW * 0.22f)
                        val isThreeDot = THREE_DOT_KEYWORDS.any { combined.contains(it) } ||
                            (combined.contains("menu") && (isImg || curClickable) && cx > screenW * 0.78f)
                        val isBottomRight = cx > screenW * 0.70f && cy > screenH * 0.65f
                        val isFab = isFabCls || (isBottomRight && (isImg || curClickable) &&
                            (combined.contains("fab") || combined.contains("new") || combined.contains("add") ||
                                combined.contains("compose") || combined.contains("status") || combined.contains("camera") || combined.contains("edit")))

                        val role = when {
                            node.isPassword -> "PASSWORD"
                            node.isEditable -> "INPUT"
                            isFab -> "FAB"
                            isThreeDot -> "3-DOT"
                            isAvatar -> "AVATAR"
                            cls.contains("button") -> "BUTTON"
                            curClickable && curLong -> "TAP/HOLD"
                            curClickable -> "TAP"
                            else -> "TEXT"
                        }

                        val priority = when (role) {
                            "PASSWORD", "INPUT", "FAB" -> 100
                            "3-DOT" -> 99
                            "BUTTON" -> 94
                            "TAP/HOLD" -> if (zone == "TOP" || zone == "BOTTOM") 95 else 86
                            "TAP" -> if (zone == "TOP" || zone == "BOTTOM") 93 else 82
                            "AVATAR" -> 28
                            else -> if (zone == "TOP" || zone == "BOTTOM") 78 else 50
                        }

                        val compactLabel = (if (role == "3-DOT" && !rawLabel.lowercase().contains("3-dot")) "$rawLabel (3-dot)" else rawLabel)
                            .replace(Regex("\\s+"), " ")
                            .take(54)

                        val dedupKey = "$role|${compactLabel.take(36)}@${cx / 22},${cy / 22}"
                        if (seen.add(dedupKey)) {
                            collected.add(
                                CandidateNode(
                                    zone = zone,
                                    pos = hPos,
                                    role = role,
                                    label = compactLabel,
                                    rect = Rect(rect),
                                    priority = priority,
                                    isEditable = node.isEditable,
                                    isAvatar = isAvatar
                                )
                            )
                        }
                    }
                }

                for (i in 0 until node.childCount) {
                    if (collected.size >= 450) break
                    walk(node.getChild(i), curClickable, curLong)
                }
            }

            walk(root, inheritedClickable = false, inheritedLongClickable = false)

            val picked = if (collected.size <= maxItems) collected
            else collected.sortedWith(compareByDescending<CandidateNode> { it.priority }.thenBy { it.rect.centerY() }).take(maxItems)

            val sb = StringBuilder()
            sb.append("ACTIVE APP: ").append(pkg).append("\n")
            var nextId = 1

            fun emitZone(title: String, items: List<CandidateNode>) {
                if (items.isEmpty()) return
                sb.append("=== ").append(title).append(" ===\n")
                val ordered = items.sortedWith(compareBy({ it.rect.centerY() / 36 }, { it.rect.centerX() }))
                ordered.forEach { item ->
                    val id = nextId++
                    indexedElements[id] = IndexedElement(id, item.label, item.role, item.rect, item.isEditable, item.isAvatar)
                    sb.append("[").append(id).append("] ").append(item.label)
                        .append(" <").append(item.role).append("|").append(item.pos).append(">\n")
                }
            }

            emitZone("TOP", picked.filter { it.zone == "TOP" })
            emitZone("MAIN", picked.filter { it.zone == "MAIN" })
            emitZone("BOTTOM", picked.filter { it.zone == "BOTTOM" })
            sb.toString().trimEnd()
        }.getOrDefault("")
    }

    /**
     * Hybrid Tap by ID:
     * 1. Finds live AccessibilityNodeInfo at stored Rect and invokes native ACTION_CLICK on exact clickable ancestor.
     * 2. Falls back to Main-Thread dispatchGesture tap if native click returns false.
     */
    private suspend fun tapById(svc: ZenithAccessibilityService, id: Int): AutomationActionResult {
        val target = indexedElements[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not in current screen map. Call action='observe' first.")

        val ok = performHybridClick(svc, target.rect, target.label, longClick = false)
        if (!ok) return AutomationActionResult(false, message = "Could not tap [$id] (${target.label}).")
        delay(360L)
        return AutomationActionResult(true, message = "Tapped [$id] \"${target.label}\".\n${buildUniversalScreenMap(svc)}")
    }

    private suspend fun longPressById(svc: ZenithAccessibilityService, id: Int): AutomationActionResult {
        val target = indexedElements[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not in current screen map. Call action='observe' first.")

        val ok = performHybridClick(svc, target.rect, target.label, longClick = true)
        if (!ok) return AutomationActionResult(false, message = "Could not long-press [$id] (${target.label}).")
        delay(420L)
        return AutomationActionResult(
            true,
            message = "Long-pressed/selected [$id] \"${target.label}\" (selected only — check updated screen below for Delete/Copy/Forward/3-dot).\n${buildUniversalScreenMap(svc)}"
        )
    }

    private suspend fun tapByText(svc: ZenithAccessibilityService, rawQuery: String): AutomationActionResult {
        return findAndInteractByText(svc, rawQuery, longClick = false)
    }

    private suspend fun longPressByText(svc: ZenithAccessibilityService, rawQuery: String): AutomationActionResult {
        return findAndInteractByText(svc, rawQuery, longClick = true)
    }

    private suspend fun findAndInteractByText(
        svc: ZenithAccessibilityService,
        rawQuery: String,
        longClick: Boolean
    ): AutomationActionResult {
        val query = rawQuery.trim()
        if (query.isEmpty()) return AutomationActionResult(false, message = "Target text cannot be empty.")

        // Refresh screen map first so live bounds & roles are always 100% up-to-date
        buildUniversalScreenMap(svc)

        val qLow = query.lowercase()
        val normQuery = ZenithAccessibilityService.normalizePhonetic(query)
        val wantsProfile = qLow.contains("profile") || qLow.contains("photo") || qLow.contains("dp") || qLow.contains("avatar")
        val wantsSearch = qLow.contains("search")
        val wantsThreeDot = THREE_DOT_KEYWORDS.any { qLow.contains(it) } || qLow == "dots"

        val scored = indexedElements.values.mapNotNull { el ->
            val lLow = el.label.lowercase()
            if (wantsSearch && (lLow.contains("voice search") || lLow.contains("search with your voice"))) return@mapNotNull null

            var score = when {
                wantsThreeDot && el.role == "3-DOT" -> 0.98
                else -> ZenithAccessibilityService.phoneticMatchScore(query, normQuery, el.label)
            }
            if (score < 0.50) return@mapNotNull null

            if (el.isAvatar && !wantsProfile) score -= 0.70
            else if (el.isAvatar && wantsProfile) score += 0.25
            else if (!wantsSearch && !wantsThreeDot && (el.isEditable || lLow.contains("ask meta ai or search"))) score -= 0.30
            else if (el.role in setOf("TAP", "TAP/HOLD", "BUTTON", "FAB", "3-DOT")) score += 0.08

            if (score >= 0.50) el to score else null
        }.sortedByDescending { it.second }

        val best = scored.firstOrNull()
            ?: return AutomationActionResult(
                false,
                message = "Screen par \"$query\" nahi mila. Try action='find_scroll' or inspect current screen:\n${buildUniversalScreenMap(svc)}"
            )

        val el = best.first
        val ok = performHybridClick(svc, el.rect, el.label, longClick = longClick)
        if (!ok) return AutomationActionResult(false, message = "Found \"${el.label}\" but click failed.")

        delay(if (longClick) 420L else 380L)
        val verb = if (longClick) "Long-pressed" else "Tapped"
        return AutomationActionResult(true, message = "$verb \"${el.label}\".\n${buildUniversalScreenMap(svc)}")
    }

    /**
     * Core reliability engine:
     * Tries native AccessibilityNodeInfo.ACTION_CLICK / ACTION_LONG_CLICK on the exact clickable
     * item ancestor (height < 48% of screen) FIRST, then falls back to Main-Thread gesture!
     */
    private suspend fun performHybridClick(
        svc: ZenithAccessibilityService,
        targetRect: Rect,
        expectedLabel: String,
        longClick: Boolean
    ): Boolean {
        val screenH = svc.resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val root = svc.rootInActiveWindow
        if (root != null) {
            val matchedNode = findBestLiveNodeAtRect(root, targetRect, expectedLabel)
            if (matchedNode != null) {
                var cur: AccessibilityNodeInfo? = matchedNode
                var depth = 0
                val ancRect = Rect()
                while (cur != null && depth <= 5) {
                    cur.getBoundsInScreen(ancRect)
                    val safeSize = !ancRect.isEmpty && ancRect.height() < (screenH * 0.48f)
                    val supports = if (longClick) cur.isLongClickable else cur.isClickable
                    if (supports && safeSize) {
                        val actionCode = if (longClick) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
                        val fired = runCatching { cur.performAction(actionCode) }.getOrDefault(false)
                        if (fired) return true
                    }
                    cur = cur.parent
                    depth++
                }
            }
        }

        // Reliable Main-Thread Gesture Fallback
        val dm = svc.resources.displayMetrics
        val safeX = targetRect.exactCenterX().coerceIn(2f, (dm.widthPixels - 2).toFloat())
        val safeY = targetRect.exactCenterY().coerceIn(2f, (dm.heightPixels - 2).toFloat())
        val duration = if (longClick) 850L else 50L
        val path = Path().apply { moveTo(safeX, safeY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()
        val (ok, _) = svc.dispatchGestureAwait(gesture, timeoutMs = duration + 1600L)
        return ok
    }

    private fun findBestLiveNodeAtRect(
        root: AccessibilityNodeInfo,
        targetRect: Rect,
        expectedLabel: String
    ): AccessibilityNodeInfo? {
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = Double.NEGATIVE_INFINITY
        val expLow = expectedLabel.lowercase().take(30)

        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser) {
                n.getBoundsInScreen(r)
                if (!r.isEmpty) {
                    val dist = kotlin.math.hypot(
                        (r.centerX() - targetRect.centerX()).toDouble(),
                        (r.centerY() - targetRect.centerY()).toDouble()
                    )
                    if (dist <= 45.0) {
                        val txt = "${n.text?.toString().orEmpty()} ${n.contentDescription?.toString().orEmpty()}".lowercase()
                        var sc = 100.0 - dist
                        if (expLow.isNotEmpty() && txt.contains(expLow)) sc += 80.0
                        if (n.isClickable) sc += 10.0
                        if (sc > bestScore) {
                            bestScore = sc
                            bestNode = n
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return bestNode
    }

    private suspend fun typeUniversal(
        svc: ZenithAccessibilityService,
        id: Int,
        text: String,
        submit: Boolean
    ): AutomationActionResult {
        if (id > 0) {
            val res = svc.typeIntoElementById(id, text, submit)
            delay(280L)
            return AutomationActionResult(res.success, message = "${res.message}\n${buildUniversalScreenMap(svc)}")
        }
        val res = svc.typeTextSmart(text, submit)
        delay(280L)
        return AutomationActionResult(res.success, message = "${res.message}\n${buildUniversalScreenMap(svc)}")
    }

    private suspend fun performUniversalScroll(svc: ZenithAccessibilityService, direction: String): AutomationActionResult {
        val dm = svc.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val (sx, sy, ex, ey) = when (direction.trim().uppercase()) {
            "UP" -> arrayOf(w * 0.5f, h * 0.28f, w * 0.5f, h * 0.78f)
            "LEFT" -> arrayOf(w * 0.85f, h * 0.5f, w * 0.15f, h * 0.5f)
            "RIGHT" -> arrayOf(w * 0.15f, h * 0.5f, w * 0.85f, h * 0.5f)
            else -> arrayOf(w * 0.5f, h * 0.76f, w * 0.5f, h * 0.24f)
        }
        val path = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 240L))
            .build()
        val (ok, detail) = svc.dispatchGestureAwait(gesture, 1700L)
        return if (ok) AutomationActionResult(true, message = "Scrolled $direction.")
        else AutomationActionResult(false, message = "Scroll failed: $detail")
    }

    private suspend fun findScrollUniversal(
        svc: ZenithAccessibilityService,
        target: String,
        direction: String,
        maxSwipes: Int
    ): AutomationActionResult {
        val clean = target.trim()
        if (clean.isEmpty()) return AutomationActionResult(false, message = "Target cannot be empty.")

        for (i in 0..maxSwipes) {
            val tap = tapByText(svc, clean)
            if (tap.success) return tap
            if (i < maxSwipes) {
                val sw = performUniversalScroll(svc, direction)
                if (!sw.success) return sw
                delay(320L)
            }
        }
        return AutomationActionResult(false, message = "$maxSwipes scrolls ke baad \"$clean\" nahi mila.\n${buildUniversalScreenMap(svc)}")
    }

    private suspend fun swipeElementUniversal(
        svc: ZenithAccessibilityService,
        id: Int,
        direction: String
    ): AutomationActionResult {
        val el = indexedElements[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call action='observe' first.")
        val dm = svc.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val sx = el.rect.exactCenterX().coerceIn(20f, w - 20f)
        val sy = el.rect.exactCenterY().coerceIn(20f, h - 20f)
        val (ex, ey) = when (direction.trim().uppercase()) {
            "LEFT" -> (sx - w * 0.48f).coerceAtLeast(12f) to sy
            "UP" -> sx to (sy - h * 0.30f).coerceAtLeast(24f)
            "DOWN" -> sx to (sy + h * 0.30f).coerceAtMost(h - 24f)
            else -> (sx + w * 0.48f).coerceAtMost(w - 12f) to sy
        }
        val path = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
            .build()
        val (ok, detail) = svc.dispatchGestureAwait(gesture, 1800L)
        if (!ok) return AutomationActionResult(false, message = "Swipe item failed: $detail")
        delay(320L)
        return AutomationActionResult(true, message = "Swiped [$id] $direction.\n${buildUniversalScreenMap(svc)}")
    }
}
