package com.zenith.assistant.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

/**
 * Turbo Universal Android Automation Engine (`android_agent`).
 * - Smart early-exit UI change polling (zero wasted fixed sleeps)
 * - Optional `batch` multi-step execution inside a single LLM turn
 * - Compact token-light screen map (48 priority controls -> ~2x faster LLM rounds)
 * - Hybrid native AccessibilityNodeInfo + Main-Thread Gesture fallback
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

    private fun getActiveWindowRoot(svc: ZenithAccessibilityService): AccessibilityNodeInfo? {
        val screenH = svc.resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val systemShadeRoot = runCatching {
            val r = Rect()
            svc.windows
                .filter { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
                .sortedByDescending { it.layer }
                .firstNotNullOfOrNull { win ->
                    win.getBoundsInScreen(r)
                    val root = win.root
                    val pkg = root?.packageName?.toString().orEmpty()
                    if (root != null && r.height() > (screenH * 0.35f) && pkg.contains("systemui", ignoreCase = true)) {
                        root
                    } else null
                }
        }.getOrNull()
        return systemShadeRoot ?: svc.rootInActiveWindow
    }

    /**
     * Lightweight fingerprint of current UI tree so we break out of waits the millisecond UI updates.
     */
    private fun quickUiFingerprint(svc: ZenithAccessibilityService): String {
        return runCatching {
            val root = getActiveWindowRoot(svc) ?: return ""
            val pkg = root.packageName?.toString().orEmpty()
            val c = root.childCount
            val sb = StringBuilder(pkg).append('#').append(c)
            for (i in 0 until minOf(c, 5)) {
                val ch = root.getChild(i)
                sb.append('|').append(ch?.childCount ?: 0).append(':').append(ch?.text?.take(10) ?: ch?.contentDescription?.take(10) ?: "")
            }
            sb.toString()
        }.getOrDefault("")
    }

    private suspend fun waitForUiTransition(
        svc: ZenithAccessibilityService,
        beforeFp: String,
        minWaitMs: Long = 90L,
        maxWaitMs: Long = 260L
    ) {
        delay(minWaitMs)
        var elapsed = minWaitMs
        while (elapsed < maxWaitMs) {
            if (quickUiFingerprint(svc) != beforeFp) {
                delay(65L) // Let inner list/buttons settle cleanly
                return
            }
            delay(50L)
            elapsed += 50L
        }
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
        maxSwipes: Int = 5,
        steps: JSONArray? = null
    ): AutomationActionResult {
        val act = action.trim().lowercase()

        if (act == "batch" && steps != null && steps.length() > 0) {
            return executeBatch(appContext, steps)
        }
        if (act == "open_app") return openAppAndObserve(appContext, target)
        if (act == "open_url") return openUrlAndObserve(appContext, target)
        if (act == "open_settings") return openSettingsAndObserve(appContext, target)

        val svc = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(
                false,
                requiresPermission = true,
                message = "Sir ji, ZENITH Accessibility Service ON kar dein."
            )

        val activeRoot = getActiveWindowRoot(svc)
        val currentPkg = activeRoot?.packageName?.toString().orEmpty()
        if (isSensitive(currentPkg) && act !in setOf("back", "home", "recents", "lock_screen", "power_menu", "notifications", "quick_settings")) {
            return AutomationActionResult(false, message = "Privacy Guard: Sensitive financial/password app ($currentPkg) blocked.")
        }

        return when (act) {
            "observe" -> {
                val map = buildUniversalScreenMap(svc)
                if (map.isBlank()) AutomationActionResult(false, message = "Active screen read nahi ho saki.")
                else AutomationActionResult(true, message = "Observed.\n$map")
            }

            "tap" -> {
                if (id > 0) tapById(svc, id)
                else if (target.isNotBlank()) tapByText(svc, target)
                else AutomationActionResult(false, message = "Provide id or target for tap.")
            }

            "tap_text" -> tapByText(svc, target)

            "long_press" -> {
                if (id > 0) longPressById(svc, id)
                else if (target.isNotBlank()) longPressByText(svc, target)
                else AutomationActionResult(false, message = "Provide id or target for long_press.")
            }

            "type" -> typeUniversal(appContext, svc, id, text, submit)

            "scroll" -> {
                val before = quickUiFingerprint(svc)
                val ok = performUniversalScroll(svc, direction)
                if (!ok.success) ok
                else {
                    waitForUiTransition(svc, before, minWaitMs = 100L, maxWaitMs = 200L)
                    AutomationActionResult(true, message = "Scrolled $direction.\n${buildUniversalScreenMap(svc)}")
                }
            }

            "find_scroll" -> findScrollUniversal(svc, target, direction, maxSwipes.coerceIn(1, 10))

            "swipe_item" -> swipeElementUniversal(svc, id, direction)

            "notifications" -> {
                val before = quickUiFingerprint(svc)
                val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                waitForUiTransition(svc, before, minWaitMs = 180L, maxWaitMs = 340L)
                AutomationActionResult(
                    ok,
                    message = if (ok) "Opened Notification Bar.\n${buildUniversalScreenMap(svc)}"
                    else "Could not open Notification Bar."
                )
            }

            "quick_settings" -> {
                val before = quickUiFingerprint(svc)
                val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
                waitForUiTransition(svc, before, minWaitMs = 200L, maxWaitMs = 380L)
                AutomationActionResult(
                    ok,
                    message = if (ok) "Opened Quick Settings.\n${buildUniversalScreenMap(svc)}"
                    else "Could not open Quick Settings."
                )
            }

            "back" -> {
                val before = quickUiFingerprint(svc)
                val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                waitForUiTransition(svc, before, minWaitMs = 110L, maxWaitMs = 240L)
                AutomationActionResult(ok, message = if (ok) "Back.\n${buildUniversalScreenMap(svc)}" else "Back failed.")
            }

            "home" -> {
                val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                AutomationActionResult(ok, message = if (ok) "Home screen." else "Home failed.")
            }

            "recents" -> {
                val before = quickUiFingerprint(svc)
                val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                waitForUiTransition(svc, before, minWaitMs = 130L, maxWaitMs = 260L)
                AutomationActionResult(ok, message = if (ok) "Recents.\n${buildUniversalScreenMap(svc)}" else "Recents failed.")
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
                message = "Unknown android_agent action '$action'. Use: observe, open_app, open_settings, notifications, quick_settings, tap, tap_text, long_press, type, scroll, find_scroll, swipe_item, batch, back, home, recents, open_url, wait."
            )
        }
    }

    /**
     * Executes up to 5 sequential actions locally on-device in ONE LLM turn (eliminating extra API latency!).
     */
    private suspend fun executeBatch(appContext: Context, steps: JSONArray): AutomationActionResult {
        val count = minOf(steps.length(), 5)
        val logs = mutableListOf<String>()
        var lastResult = AutomationActionResult(true, message = "Empty batch.")
        for (i in 0 until count) {
            val stepObj = steps.optJSONObject(i) ?: continue
            val stepAct = stepObj.optString("action").trim()
            if (stepAct.isEmpty() || stepAct.equals("batch", ignoreCase = true)) continue
            val res = execute(
                appContext = appContext,
                action = stepAct,
                target = stepObj.optString("target", ""),
                id = stepObj.optInt("id", -1),
                text = stepObj.optString("text", ""),
                submit = stepObj.optBoolean("submit", false),
                direction = stepObj.optString("direction", "DOWN"),
                seconds = stepObj.optInt("seconds", 2),
                maxSwipes = stepObj.optInt("maxSwipes", 5)
            )
            lastResult = res
            val shortMsg = res.message.substringBefore("\nACTIVE APP:").trim()
            logs.add("${i + 1}. $stepAct: $shortMsg")
            if (!res.success) {
                return AutomationActionResult(false, res.requiresPermission, "Batch stopped at step ${i + 1}:\n${logs.joinToString("\n")}\n${res.message.substringAfter("\n", "")}")
            }
        }
        val finalScreen = ZenithAccessibilityService.instance?.let { buildUniversalScreenMap(it) }.orEmpty()
        return AutomationActionResult(true, message = "Batch done (${logs.size} steps): ${logs.joinToString(" -> ")}\n$finalScreen")
    }

    private suspend fun openSettingsAndObserve(appContext: Context, section: String): AutomationActionResult {
        val sec = section.trim().lowercase()
        val intentAction = when (sec) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "mobile_data", "data", "sim" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "hotspot", "tethering", "wireless" -> Settings.ACTION_WIRELESS_SETTINGS
            "airplane", "flight" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "display", "screen", "dark_mode", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume", "audio" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "notifications" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "privacy" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.ACTION_PRIVACY_SETTINGS else Settings.ACTION_SETTINGS
            "date", "time" -> Settings.ACTION_DATE_SETTINGS
            "developer" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val svc = ZenithAccessibilityService.instance
        val before = svc?.let { quickUiFingerprint(it) }.orEmpty()
        val opened = runCatching {
            appContext.startActivity(Intent(intentAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrElse {
            runCatching {
                appContext.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
        }
        if (!opened) return AutomationActionResult(false, message = "Could not open Settings ($section).")
        if (svc != null) {
            waitForUiTransition(svc, before, minWaitMs = 180L, maxWaitMs = 750L)
            return AutomationActionResult(true, message = "Opened Settings (${sec.ifBlank { "main" }}).\n${buildUniversalScreenMap(svc)}")
        }
        return AutomationActionResult(true, message = "Opened Settings (${sec.ifBlank { "main" }}).")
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

        // Fast 100ms polling up to 1.4s — breaks immediately as soon as app renders!
        val svc = ZenithAccessibilityService.instance
        if (svc != null) {
            var waited = 0L
            while (waited < 1400L) {
                delay(100L)
                waited += 100L
                val fgPkg = svc.rootInActiveWindow?.packageName?.toString().orEmpty()
                if (fgPkg == targetPkg) {
                    delay(140L)
                    break
                }
            }
            val map = buildUniversalScreenMap(svc)
            return AutomationActionResult(true, message = "Opened $label.\n$map")
        }
        return AutomationActionResult(true, message = "Opened $label.")
    }

    private suspend fun openUrlAndObserve(appContext: Context, rawUrl: String): AutomationActionResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return AutomationActionResult(false, message = "URL is required.")
        val url = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
        val svc = ZenithAccessibilityService.instance
        val before = svc?.let { quickUiFingerprint(it) }.orEmpty()
        val ok = runCatching {
            appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        if (!ok) return AutomationActionResult(false, message = "Could not open URL: $url")
        if (svc != null) {
            waitForUiTransition(svc, before, minWaitMs = 250L, maxWaitMs = 800L)
            return AutomationActionResult(true, message = "Opened $url.\n${buildUniversalScreenMap(svc)}")
        }
        return AutomationActionResult(true, message = "Opened $url.")
    }

    /**
     * Compact, Token-Diet Universal Screen Map (48 highest-priority interactive items).
     * Cuts LLM input tokens ~50% per round -> noticeably faster responses on every step!
     */
    fun buildUniversalScreenMap(svc: ZenithAccessibilityService, maxItems: Int = 48): String {
        return runCatching {
            val root = getActiveWindowRoot(svc) ?: return ""
            val pkg = root.packageName?.toString().orEmpty()
            if (isSensitive(pkg)) return "[PRIVACY GUARD: Sensitive app $pkg]"

            indexedElements.clear()
            val dm = svc.resources.displayMetrics
            val screenW = dm.widthPixels.coerceAtLeast(1)
            val screenH = dm.heightPixels.coerceAtLeast(1)
            val density = dm.density.coerceAtLeast(1f)

            data class CandidateNode(
                val zone: String,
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
                if (node == null || collected.size >= 360) return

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
                    val isSwitch = node.isCheckable || cls.contains("switch") || cls.contains("checkbox") || cls.contains("toggle")

                    val rawLabel = when {
                        text.isNotEmpty() && isSwitch -> "$text[${if (node.isChecked) "ON" else "OFF"}]"
                        text.isNotEmpty() -> text
                        desc.isNotEmpty() && isSwitch -> "$desc[${if (node.isChecked) "ON" else "OFF"}]"
                        desc.isNotEmpty() -> desc
                        node.isEditable -> if (resHint.isNotEmpty()) "Input($resHint)" else "Input"
                        isSwitch && resHint.isNotEmpty() -> "$resHint[${if (node.isChecked) "ON" else "OFF"}]"
                        (curClickable || isImg || isFabCls) && resHint.isNotEmpty() -> resHint
                        else -> ""
                    }

                    if (rawLabel.isNotEmpty() && !rect.isEmpty && rect.width() > 6 && rect.height() > 6) {
                        val cx = rect.centerX()
                        val cy = rect.centerY()
                        val zone = when {
                            cy < screenH * 0.13f -> "TOP"
                            cy > screenH * 0.85f -> "BOT"
                            else -> "MAIN"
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
                            node.isPassword -> "PWD"
                            node.isEditable -> "INPUT"
                            isFab -> "FAB"
                            isThreeDot -> "3-DOT"
                            isSwitch -> "TOGGLE"
                            isAvatar -> "AVATAR"
                            cls.contains("button") -> "BTN"
                            curClickable && curLong -> "TAP/HOLD"
                            curClickable -> "TAP"
                            else -> "TXT"
                        }

                        val priority = when (role) {
                            "PWD", "INPUT", "FAB" -> 100
                            "3-DOT" -> 99
                            "TOGGLE" -> 97
                            "BTN" -> 94
                            "TAP/HOLD" -> if (zone == "TOP" || zone == "BOT") 95 else 86
                            "TAP" -> if (zone == "TOP" || zone == "BOT") 93 else 82
                            "AVATAR" -> 25
                            else -> if (zone == "TOP" || zone == "BOT") 76 else 48
                        }

                        val compactLabel = (if (role == "3-DOT" && !rawLabel.lowercase().contains("3-dot")) "$rawLabel(3-dot)" else rawLabel)
                            .replace(Regex("\\s+"), " ")
                            .take(44)

                        val dedupKey = "$role|${compactLabel.take(30)}@${cx / 22},${cy / 22}"
                        if (seen.add(dedupKey)) {
                            collected.add(
                                CandidateNode(zone, role, compactLabel, Rect(rect), priority, node.isEditable, isAvatar)
                            )
                        }
                    }
                }

                for (i in 0 until node.childCount) {
                    if (collected.size >= 360) break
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
                sb.append(title).append(": ")
                val ordered = items.sortedWith(compareBy({ it.rect.centerY() / 36 }, { it.rect.centerX() }))
                ordered.forEachIndexed { idx, item ->
                    val id = nextId++
                    indexedElements[id] = IndexedElement(id, item.label, item.role, item.rect, item.isEditable, item.isAvatar)
                    if (idx > 0) sb.append(" | ")
                    sb.append("[").append(id).append("]").append(item.label).append("<").append(item.role).append(">")
                }
                sb.append("\n")
            }

            emitZone("TOP", picked.filter { it.zone == "TOP" })
            emitZone("MAIN", picked.filter { it.zone == "MAIN" })
            emitZone("BOT", picked.filter { it.zone == "BOT" })
            sb.toString().trimEnd()
        }.getOrDefault("")
    }

    private suspend fun tapById(svc: ZenithAccessibilityService, id: Int): AutomationActionResult {
        val target = indexedElements[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not in current screen map. Call observe first.")
        val before = quickUiFingerprint(svc)
        val ok = performHybridClick(svc, target.rect, target.label, longClick = false)
        if (!ok) return AutomationActionResult(false, message = "Could not tap [$id] (${target.label}).")
        waitForUiTransition(svc, before, minWaitMs = 95L, maxWaitMs = 260L)
        return AutomationActionResult(true, message = "Tapped [$id] \"${target.label}\".\n${buildUniversalScreenMap(svc)}")
    }

    private suspend fun longPressById(svc: ZenithAccessibilityService, id: Int): AutomationActionResult {
        val target = indexedElements[id]
            ?: return AutomationActionResult(false, message = "Element [$id] not in current screen map. Call observe first.")
        val before = quickUiFingerprint(svc)
        val ok = performHybridClick(svc, target.rect, target.label, longClick = true)
        if (!ok) return AutomationActionResult(false, message = "Could not long-press [$id] (${target.label}).")
        waitForUiTransition(svc, before, minWaitMs = 120L, maxWaitMs = 300L)
        return AutomationActionResult(
            true,
            message = "Selected [$id] \"${target.label}\" (check screen for Delete/Copy/Forward/3-dot).\n${buildUniversalScreenMap(svc)}"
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
            else if (el.role in setOf("TAP", "TAP/HOLD", "BTN", "FAB", "3-DOT", "TOGGLE")) score += 0.08

            if (score >= 0.50) el to score else null
        }.sortedByDescending { it.second }

        val best = scored.firstOrNull()
            ?: return AutomationActionResult(
                false,
                message = "Screen par \"$query\" nahi mila. Try find_scroll:\n${buildUniversalScreenMap(svc)}"
            )

        val el = best.first
        val before = quickUiFingerprint(svc)
        val ok = performHybridClick(svc, el.rect, el.label, longClick = longClick)
        if (!ok) return AutomationActionResult(false, message = "Found \"${el.label}\" but click failed.")

        waitForUiTransition(svc, before, minWaitMs = 95L, maxWaitMs = 280L)
        val verb = if (longClick) "Selected" else "Tapped"
        return AutomationActionResult(true, message = "$verb \"${el.label}\".\n${buildUniversalScreenMap(svc)}")
    }

    private suspend fun performHybridClick(
        svc: ZenithAccessibilityService,
        targetRect: Rect,
        expectedLabel: String,
        longClick: Boolean
    ): Boolean {
        val screenH = svc.resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val root = getActiveWindowRoot(svc)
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

        val dm = svc.resources.displayMetrics
        val safeX = targetRect.exactCenterX().coerceIn(2f, (dm.widthPixels - 2).toFloat())
        val safeY = targetRect.exactCenterY().coerceIn(2f, (dm.heightPixels - 2).toFloat())
        val duration = if (longClick) 650L else 35L
        val path = Path().apply { moveTo(safeX, safeY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()
        val (ok, _) = svc.dispatchGestureAwait(gesture, timeoutMs = duration + 1300L)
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
        val expLow = expectedLabel.lowercase().take(26)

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
                        if (n.isClickable || n.isCheckable) sc += 10.0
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
        appContext: Context,
        svc: ZenithAccessibilityService,
        id: Int,
        text: String,
        submit: Boolean
    ): AutomationActionResult {
        val root0 = getActiveWindowRoot(svc)
            ?: return AutomationActionResult(false, message = "No active window to type into.")

        val targetEl = when {
            id > 0 -> indexedElements[id]
            else -> indexedElements.values.firstOrNull { it.isEditable }
        }

        var editNode: AccessibilityNodeInfo? = null
        if (targetEl != null) {
            editNode = findEditableNearRect(root0, targetEl.rect)
            if (editNode == null) {
                performHybridClick(svc, targetEl.rect, targetEl.label, longClick = false)
                delay(150L)
                val freshRoot = getActiveWindowRoot(svc) ?: root0
                editNode = findEditableNearRect(freshRoot, targetEl.rect)
                    ?: freshRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?: findFirstEditableNode(freshRoot)
            }
        } else {
            editNode = root0.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditableNode(root0)
        }

        if (editNode == null) {
            return AutomationActionResult(
                false,
                message = "Active text input box nahi mila. Pehle input box tap karein.\n${buildUniversalScreenMap(svc)}"
            )
        }

        runCatching { editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        runCatching { editNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        delay(45L)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var typedOk = runCatching { editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)

        if (!typedOk) {
            typedOk = runCatching {
                val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ZENITH_INPUT", text))
                editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                editNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }.getOrDefault(false)
        }

        if (!typedOk) {
            return AutomationActionResult(false, message = "Text input box mein likha nahi ja saka.\n${buildUniversalScreenMap(svc)}")
        }

        if (!submit) {
            delay(80L)
            return AutomationActionResult(true, message = "Typed \"$text\" (not sent).\n${buildUniversalScreenMap(svc)}")
        }

        // Fast poll up to 220ms for Send button to swap in (usually appears in 50-100ms!)
        var waited = 0L
        while (waited < 220L) {
            delay(55L)
            waited += 55L
            if (getActiveWindowRoot(svc)?.let { findExplicitSendButton(it) } != null) break
        }

        val (sentOk, sendMsg) = submitActiveInputVerified(svc, editNode, text)
        delay(120L)
        return AutomationActionResult(sentOk, message = "$sendMsg\n${buildUniversalScreenMap(svc)}")
    }

    private suspend fun submitActiveInputVerified(
        svc: ZenithAccessibilityService,
        inputNode: AccessibilityNodeInfo,
        typedText: String
    ): Pair<Boolean, String> {
        val inputRect = Rect()
        runCatching { inputNode.getBoundsInScreen(inputRect) }

        val freshRoot1 = getActiveWindowRoot(svc)
        val sendNode = freshRoot1?.let { findExplicitSendButton(it) }
        if (sendNode != null) {
            val r = Rect()
            sendNode.getBoundsInScreen(r)
            var ok = false
            var c: AccessibilityNodeInfo? = sendNode
            var depth = 0
            while (c != null && depth <= 3) {
                if (c.isClickable) {
                    ok = runCatching { c.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
                    if (ok) break
                }
                c = c.parent
                depth++
            }
            if (!ok && !r.isEmpty) {
                val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
                val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 35L)).build()
                ok = svc.dispatchGestureAwait(g, 1200L).first
            }
            if (ok) {
                delay(90L)
                return true to "Sent \"$typedText\"."
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val imeOk = runCatching {
                inputNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }.getOrDefault(false)
            if (imeOk) {
                delay(160L)
                if (didSubmitTakeEffect(inputNode, typedText)) return true to "Submitted \"$typedText\"."
            }
        }

        val kbRect = findKeyboardSubmitKeyRect(svc)
        if (kbRect != null) {
            val path = Path().apply { moveTo(kbRect.exactCenterX(), kbRect.exactCenterY()) }
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 35L)).build()
            if (svc.dispatchGestureAwait(g, 1200L).first) {
                delay(180L)
                if (didSubmitTakeEffect(inputNode, typedText)) return true to "Submitted \"$typedText\"."
            }
        }

        val freshRoot4 = getActiveWindowRoot(svc)
        val sugRect = freshRoot4?.let { findMatchingSuggestionRect(it, inputRect, typedText) }
        if (sugRect != null) {
            val path = Path().apply { moveTo(sugRect.exactCenterX(), sugRect.exactCenterY()) }
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 35L)).build()
            if (svc.dispatchGestureAwait(g, 1200L).first) {
                delay(180L)
                return true to "Submitted \"$typedText\"."
            }
        }

        return false to "Typed \"$typedText\", lekin Send/Submit auto-confirm nahi hua."
    }

    private fun didSubmitTakeEffect(inputNode: AccessibilityNodeInfo, typedText: String): Boolean {
        val refreshed = runCatching { inputNode.refresh() }.getOrDefault(false)
        if (!refreshed) return true
        if (!inputNode.isVisibleToUser || !inputNode.isFocused) return true
        val cur = inputNode.text?.toString()?.trim().orEmpty()
        return cur.isEmpty() && typedText.isNotBlank()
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

    private fun findKeyboardSubmitKeyRect(svc: ZenithAccessibilityService): Rect? {
        return runCatching {
            val imeWin = svc.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return@runCatching null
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
        val normTyped = ZenithAccessibilityService.normalizePhonetic(typedText)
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
                        val score = ZenithAccessibilityService.phoneticMatchScore(typedText, normTyped, label)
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

    private fun findEditableNearRect(root: AccessibilityNodeInfo, targetRect: Rect): AccessibilityNodeInfo? {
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
                    val dist = kotlin.math.hypot(
                        (r.centerX() - targetRect.centerX()).toDouble(),
                        (r.centerY() - targetRect.centerY()).toDouble()
                    )
                    if (dist < bestDist && (Rect.intersects(r, targetRect) || dist < 180.0)) {
                        bestDist = dist
                        best = n
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return best
    }

    private fun findFirstEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser && n.isEditable) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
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
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 150L))
            .build()
        val (ok, detail) = svc.dispatchGestureAwait(gesture, 1400L)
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
                delay(160L)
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
            ?: return AutomationActionResult(false, message = "Element [$id] not found. Call observe first.")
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
        val before = quickUiFingerprint(svc)
        val path = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 170L))
            .build()
        val (ok, detail) = svc.dispatchGestureAwait(gesture, 1500L)
        if (!ok) return AutomationActionResult(false, message = "Swipe item failed: $detail")
        waitForUiTransition(svc, before, minWaitMs = 95L, maxWaitMs = 240L)
        return AutomationActionResult(true, message = "Swiped [$id] $direction.\n${buildUniversalScreenMap(svc)}")
    }
}
