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
 * Master Universal Android Automation Engine (`android_agent` v2.1).
 * Controls ANY Android app + Quick Settings / Notification Bar + Origin App Return
 * using Hybrid Native AccessibilityNodeInfo + Main-Thread Gesture fallback.
 */
object UniversalAndroidAgent {

    private data class IndexedElement(
        val id: Int,
        val label: String,
        val role: String,
        val rect: Rect,
        val isEditable: Boolean,
        val isAvatar: Boolean,
        val generation: Int = 0
    )

    private val indexedElements = ConcurrentHashMap<Int, IndexedElement>()
    @Volatile private var screenGeneration: Int = 0
    @Volatile private var lastExternalScreenMap: String = ""
    private val sessionStepLogs = java.util.Collections.synchronizedList(mutableListOf<AgentStepLog>())

    fun clearSessionLogs() {
        sessionStepLogs.clear()
    }

    fun getSessionLogs(): List<AgentStepLog> = synchronized(sessionStepLogs) { sessionStepLogs.toList() }

    private fun recordStep(
        state: AgentTaskState,
        objective: String,
        target: String,
        action: String,
        execResult: String,
        verifyResult: String,
        changed: Boolean,
        screenSummary: String,
        failureReason: String? = null
    ): AgentStepLog {
        val entry = AgentStepLog(
            stepNumber = sessionStepLogs.size + 1,
            taskState = state,
            objective = objective,
            selectedTarget = target,
            actionDispatched = action,
            executionResult = execResult,
            verificationResult = verifyResult,
            screenChanged = changed,
            newScreenSummary = screenSummary,
            failureReason = failureReason
        )
        sessionStepLogs.add(entry)
        return entry
    }""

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

    private fun quickUiFingerprint(svc: ZenithAccessibilityService): String {
        return runCatching {
            val root = getActiveWindowRoot(svc) ?: return ""
            val pkg = root.packageName?.toString().orEmpty()
            val c = root.childCount
            val sb = StringBuilder(pkg).append('#').append(c)
            for (i in 0 until minOf(c, 6)) {
                val ch = root.getChild(i)
                sb.append('|').append(ch?.childCount ?: 0)
                    .append(':').append(ch?.text?.toString()?.take(14) ?: ch?.contentDescription?.toString()?.take(14) ?: "")
            }
            sb.toString()
        }.getOrDefault("")
    }

    private suspend fun waitForUiTransition(
        svc: ZenithAccessibilityService,
        beforeFp: String,
        minWaitMs: Long = 90L,
        maxWaitMs: Long = 280L
    ): Boolean {
        delay(minWaitMs)
        var elapsed = minWaitMs
        while (elapsed < maxWaitMs) {
            if (quickUiFingerprint(svc) != beforeFp) {
                delay(70L)
                return true
            }
            delay(50L)
            elapsed += 50L
        }
        return quickUiFingerprint(svc) != beforeFp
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
        steps: JSONArray? = null,
        detailed: Boolean = false,
        clear: Boolean = false
    ): AutomationActionResult {
        val act = action.trim().lowercase()

        if (act == "batch" && steps != null && steps.length() > 0) {
            return executeBatch(appContext, steps)
        }
        if (act == "open_app") return openAppAndObserve(appContext, target)
        if (act == "open_url") return openUrlAndObserve(appContext, target)
        if (act == "open_settings") return openSettingsAndObserve(appContext, target)
        if (act == "return_to_zenith" || act == "return_home_app") return returnToZenithApp(appContext)

        val svc = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(
                false,
                requiresPermission = true,
                message = "Sir ji, ZENITH Accessibility Service ON kar dein."
            )

        val activeRoot = getActiveWindowRoot(svc)
        val currentPkg = activeRoot?.packageName?.toString().orEmpty()
        if (isSensitive(currentPkg) && act !in setOf("back", "home", "recents", "lock_screen", "power_menu", "notifications", "quick_settings", "close_bar")) {
            return AutomationActionResult(false, message = "Privacy Guard: Sensitive financial/password app ($currentPkg) blocked.")
        }

        return when (act) {
            "observe" -> {
                val map = buildUniversalScreenMap(
                    svc,
                    maxItems = if (detailed) 72 else 52,
                    maxLabelChars = if (detailed) 160 else 68
                )
                if (map.isBlank()) {
                    val log = recordStep(
                        AgentTaskState.FAILED, "Observe active screen", currentPkg, "observe",
                        "Failed to read screen", "No window root available", false, "", "Active screen unavailable"
                    )
                    AutomationActionResult(
                        success = false,
                        message = "Active screen could not be read.",
                        taskState = AgentTaskState.FAILED,
                        verified = false,
                        stepLog = log
                    )
                } else {
                    val semantic = SemanticScreenInterpreter.buildSemanticHeader(currentPkg, map)
                    val log = recordStep(
                        AgentTaskState.OBSERVING, "Observe active screen", currentPkg, "observe",
                        "Screen captured", "Observation ready (task still in progress — select next action)", false, semantic
                    )
                    AutomationActionResult(
                        success = true,
                        message = "SCREEN OBSERVATION (Task still in progress — execute next required step):\n$semantic\n[RAW_UI_TREE]\n$map",
                        taskState = AgentTaskState.OBSERVING,
                        verified = true,
                        screenChanged = false,
                        semanticSummary = semantic,
                        stepLog = log
                    )
                }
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

            "type" -> typeUniversal(appContext, svc, id, text, submit, clearOnly = clear && text.isEmpty())

            "scroll" -> {
                val before = quickUiFingerprint(svc)
                val ok = performUniversalScroll(svc, direction)
                if (!ok.success) ok
                else {
                    val changed = waitForUiTransition(svc, before, minWaitMs = 130L, maxWaitMs = 280L)
                    val note = if (changed) "" else " [Screen unchanged — end of list or still loading]"
                    AutomationActionResult(
                        true,
                        message = "Scrolled $direction.$note\n${buildUniversalScreenMap(svc, maxItems = if (detailed) 72 else 52, maxLabelChars = if (detailed) 150 else 68)}"
                    )
                }
            }

            "find_scroll" -> findScrollUniversal(svc, target, direction, maxSwipes.coerceIn(1, 18))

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

            "close_bar" -> closeNotificationShade(svc)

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
                message = "Unknown android_agent action '$action'. Use: observe, open_app, open_settings, return_to_zenith, notifications, quick_settings, close_bar, tap, tap_text, long_press, type, scroll, find_scroll, swipe_item, batch, back, home, recents, open_url, wait."
            )
        }
    }

    private suspend fun returnToZenithApp(appContext: Context): AutomationActionResult {
        val launch = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)
            ?: return AutomationActionResult(false, message = "Could not bring ZENITH app to front.")
        launch.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        val ok = runCatching {
            appContext.startActivity(launch)
            true
        }.getOrDefault(false)
        if (ok) delay(280L)
        val memNote = if (ok && lastExternalScreenMap.isNotBlank()) {
            "\n[RETAINED SCREEN MEMORY BEFORE RETURN — USE THIS TO REPORT TO MASTER]\n$lastExternalScreenMap"
        } else ""
        return AutomationActionResult(
            ok,
            message = if (ok) "Returned to ZENITH chat.$memNote" else "Could not return to ZENITH chat."
        )
    }

    private fun isSystemShadeOpen(svc: ZenithAccessibilityService): Boolean {
        val screenH = svc.resources.displayMetrics.heightPixels.coerceAtLeast(1)
        return runCatching {
            val r = Rect()
            svc.windows.any { win ->
                if (win.type != AccessibilityWindowInfo.TYPE_SYSTEM) return@any false
                win.getBoundsInScreen(r)
                val pkg = win.root?.packageName?.toString().orEmpty()
                r.height() > (screenH * 0.35f) && pkg.contains("systemui", ignoreCase = true)
            }
        }.getOrDefault(false)
    }

    private suspend fun closeNotificationShade(svc: ZenithAccessibilityService): AutomationActionResult {
        // Layer 1: Android 12+ official shade dismiss
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) }
            delay(220L)
        }

        // Layer 2: If expanded 2-level Quick Settings is still open, press Back
        if (isSystemShadeOpen(svc)) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            delay(220L)
        }

        // Layer 3: If STILL open on custom OEM ROMs (OPPO/Samsung/MIUI), swipe up from bottom edge cleanly
        if (isSystemShadeOpen(svc)) {
            val dm = svc.resources.displayMetrics
            val w = dm.widthPixels.toFloat()
            val h = dm.heightPixels.toFloat()
            val path = Path().apply {
                moveTo(w * 0.5f, h * 0.94f)
                lineTo(w * 0.5f, h * 0.12f)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 170L))
                .build()
            svc.dispatchGestureAwait(gesture, 1300L)
            delay(220L)
        }

        val stillOpen = isSystemShadeOpen(svc)
        val memNote = if (lastExternalScreenMap.isNotBlank()) {
            "\n[RETAINED TOP-BAR MEMORY BEFORE CLOSE — USE THIS TO REPORT]\n$lastExternalScreenMap"
        } else ""
        return AutomationActionResult(
            !stillOpen,
            message = if (!stillOpen) "Closed top bar cleanly.$memNote"
            else "Top bar close attempted (may still be partially open).$memNote"
        )
    }

    /**
     * Executes up to 6 sequential actions locally on-device in ONE LLM turn:
     * - Stale numeric ID guard: prevents clicking shifted IDs after a prior step changes the screen!
     * - Post-submit content load wait: gives YouTube/Search results time to render before scrolling!
     */
    private suspend fun executeBatch(appContext: Context, steps: JSONArray): AutomationActionResult {
        val count = minOf(steps.length(), 6)
        val logs = mutableListOf<String>()
        var screenMutated = false
        var lastDetailed = false

        for (i in 0 until count) {
            val stepObj = steps.optJSONObject(i) ?: continue
            val stepAct = stepObj.optString("action").trim().lowercase()
            if (stepAct.isEmpty() || stepAct == "batch") continue

            val stepId = stepObj.optInt("id", -1)
            val stepTarget = stepObj.optString("target", "")
            val stepSubmit = stepObj.optBoolean("submit", false)
            val stepDetailed = stepObj.optBoolean("detailed", false)
            if (stepDetailed) lastDetailed = true

            // Guard against Bug #5: never use a stale numeric ID after an earlier step changed the UI
            if (screenMutated && stepId > 0 && stepTarget.isBlank() && stepAct in setOf("tap", "long_press", "swipe_item")) {
                val freshMap = ZenithAccessibilityService.instance?.let { buildUniversalScreenMap(it) }.orEmpty()
                return AutomationActionResult(
                    true,
                    message = "Batch paused before step ${i + 1} (screen changed, pick fresh ID from below): ${logs.joinToString(" -> ")}\n$freshMap"
                )
            }

            val svcBefore = ZenithAccessibilityService.instance
            val fpBefore = svcBefore?.let { quickUiFingerprint(it) }.orEmpty()

            val res = execute(
                appContext = appContext,
                action = stepAct,
                target = stepTarget,
                id = stepId,
                text = stepObj.optString("text", ""),
                submit = stepSubmit,
                direction = stepObj.optString("direction", "DOWN"),
                seconds = stepObj.optInt("seconds", 2),
                maxSwipes = stepObj.optInt("maxSwipes", 5),
                detailed = stepDetailed,
                clear = stepObj.optBoolean("clear", false)
            )

            val shortMsg = res.message.substringBefore("\nACTIVE APP:").trim()
            logs.add("${i + 1}. $stepAct: $shortMsg")

            if (!res.success) {
                return AutomationActionResult(
                    false,
                    res.requiresPermission,
                    "Batch stopped at step ${i + 1}:\n${logs.joinToString("\n")}\n${res.message.substringAfter("\n", "")}"
                )
            }

            if (stepAct in setOf("open_app", "open_settings", "tap", "tap_text", "long_press", "scroll", "back", "notifications", "quick_settings", "close_bar")) {
                screenMutated = true
            }

            // Bug #7 Fix: after submitting a search (e.g. YouTube), wait smartly for results to finish loading before scrolling!
            if (stepAct == "type" && stepSubmit && i < count - 1 && svcBefore != null) {
                val afterSubmitFp = quickUiFingerprint(svcBefore)
                waitForUiTransition(svcBefore, afterSubmitFp, minWaitMs = 450L, maxWaitMs = 1350L)
                screenMutated = true
            } else if (svcBefore != null && fpBefore != quickUiFingerprint(svcBefore)) {
                screenMutated = true
            }
        }

        val finalScreen = ZenithAccessibilityService.instance?.let {
            buildUniversalScreenMap(it, maxItems = if (lastDetailed) 72 else 52, maxLabelChars = if (lastDetailed) 160 else 68)
        }.orEmpty()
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
            val semantic = SemanticScreenInterpreter.buildSemanticHeader(targetPkg, map)
            val log = recordStep(
                AgentTaskState.VERIFYING, "Open $label", label, "open_app($label)",
                "Launched $label", "Foreground app verified ($targetPkg)", true, semantic
            )
            return AutomationActionResult(
                success = true,
                message = "Opened $label.\n$semantic\n[RAW_UI_TREE]\n$map",
                taskState = AgentTaskState.VERIFYING,
                verified = true,
                screenChanged = true,
                semanticSummary = semantic,
                stepLog = log
            )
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

    fun buildUniversalScreenMap(
        svc: ZenithAccessibilityService,
        maxItems: Int = 52,
        maxLabelChars: Int = 68
    ): String {
        return runCatching {
            val root = getActiveWindowRoot(svc) ?: return ""
            val pkg = root.packageName?.toString().orEmpty()
            if (isSensitive(pkg)) return "[PRIVACY GUARD: Sensitive app $pkg]"

            indexedElements.clear()
            val currentGen = ++screenGeneration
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
                if (node == null || collected.size >= 380) return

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
                            else -> if (zone == "TOP" || zone == "BOT") 76 else 52
                        }

                        val compactLabel = (if (role == "3-DOT" && !rawLabel.lowercase().contains("3-dot")) "$rawLabel(3-dot)" else rawLabel)
                            .replace(Regex("\\s+"), " ")
                            .take(maxLabelChars)

                        val dedupKey = "$role|${compactLabel.take(36)}@${cx / 22},${cy / 22}"
                        if (seen.add(dedupKey)) {
                            collected.add(
                                CandidateNode(zone, role, compactLabel, Rect(rect), priority, node.isEditable, isAvatar)
                            )
                        }
                    }
                }

                for (i in 0 until node.childCount) {
                    if (collected.size >= 380) break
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
                    indexedElements[id] = IndexedElement(id, item.label, item.role, item.rect, item.isEditable, item.isAvatar, currentGen)
                    if (idx > 0) sb.append(" | ")
                    sb.append("[").append(id).append("]").append(item.label).append("<").append(item.role).append(">")
                }
                sb.append("\n")
            }

            emitZone("TOP", picked.filter { it.zone == "TOP" })
            emitZone("MAIN", picked.filter { it.zone == "MAIN" })
            emitZone("BOT", picked.filter { it.zone == "BOT" })
            val finalMap = sb.toString().trimEnd()
            if (pkg.isNotBlank() && pkg != svc.packageName && finalMap.isNotBlank()) {
                lastExternalScreenMap = finalMap
            }
            finalMap
        }.getOrDefault("")
    }

    private suspend fun performDirectCoordinateTap(
        svc: ZenithAccessibilityService,
        rect: Rect,
        longClick: Boolean = false
    ): Boolean {
        val dm = svc.resources.displayMetrics
        val safeX = rect.exactCenterX().coerceIn(2f, (dm.widthPixels - 2).toFloat())
        val safeY = rect.exactCenterY().coerceIn(2f, (dm.heightPixels - 2).toFloat())
        val duration = if (longClick) 650L else 40L
        val path = Path().apply { moveTo(safeX, safeY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()
        return svc.dispatchGestureAwait(gesture, timeoutMs = duration + 1300L).first
    }

    private suspend fun tapById(svc: ZenithAccessibilityService, id: Int): AutomationActionResult {
        val target = indexedElements[id]
            ?: return AutomationActionResult(false, message = "Element [$id] is not in the current screen map. Re-observing required.")
        if (target.generation != screenGeneration) {
            val freshMap = buildUniversalScreenMap(svc)
            val pkg = getActiveWindowRoot(svc)?.packageName?.toString().orEmpty()
            val semantic = SemanticScreenInterpreter.buildSemanticHeader(pkg, freshMap)
            val log = recordStep(
                AgentTaskState.RECOVERING, "Tap element [$id]", target.label, "tap($id)",
                "Aborted stale target (gen ${target.generation} != $screenGeneration)",
                "Refreshed observation; resolve target on current screen", false, semantic, "Stale UI element ID"
            )
            return AutomationActionResult(
                success = false,
                message = "Target [$id] (${target.label}) became stale because the screen changed. Fresh screen:\n$semantic\n[RAW_UI_TREE]\n$freshMap",
                taskState = AgentTaskState.RECOVERING,
                verified = false,
                semanticSummary = semantic,
                stepLog = log
            )
        }

        val safety = AutomationSafetyGate.assessAction("tap", target.label)
        if (safety.verdict != SafetyVerdict.ALLOW) {
            val log = recordStep(
                AgentTaskState.BLOCKED, "Tap ${target.label}", target.label, "tap($id)",
                "Blocked by safety gate", safety.reason, false, "", safety.reason
            )
            return AutomationActionResult(
                success = false,
                message = safety.reason,
                taskState = AgentTaskState.BLOCKED,
                verified = false,
                stepLog = log
            )
        }

        val before = quickUiFingerprint(svc)
        val ok = performHybridClick(svc, target.rect, target.label, longClick = false)
        if (!ok) {
            val log = recordStep(
                AgentTaskState.FAILED, "Tap ${target.label}", target.label, "tap($id)",
                "Click dispatch failed", "Unverified", false, "", "Gesture/node click rejected"
            )
            return AutomationActionResult(false, message = "Could not tap [${target.id}] (${target.label}).", taskState = AgentTaskState.FAILED, verified = false, stepLog = log)
        }

        val isMenuTrigger = target.role == "3-DOT"
        var changed = waitForUiTransition(svc, before, minWaitMs = if (isMenuTrigger) 220L else 110L, maxWaitMs = if (isMenuTrigger) 520L else 320L)
        if (!changed) {
            performDirectCoordinateTap(svc, target.rect, longClick = false)
            changed = waitForUiTransition(svc, before, minWaitMs = 150L, maxWaitMs = 380L)
        }
        if (!changed && target.label.isNotBlank()) {
            svc.findAndTapSmart(target.label, preferProfile = false)
            changed = waitForUiTransition(svc, before, minWaitMs = 150L, maxWaitMs = 360L)
        }

        val updatedMap = buildUniversalScreenMap(svc)
        val pkg = getActiveWindowRoot(svc)?.packageName?.toString().orEmpty()
        val semantic = SemanticScreenInterpreter.buildSemanticHeader(pkg, updatedMap)
        val verifyNote = if (changed) "Screen transitioned as expected" else "Warning: screen did not change after tap & recovery"
        val log = recordStep(
            state = if (changed) AgentTaskState.VERIFYING else AgentTaskState.RECOVERING,
            objective = "Tap ${target.label}",
            target = target.label,
            action = "tap($id)",
            execResult = "Tapped ${target.label}",
            verifyResult = verifyNote,
            changed = changed,
            screenSummary = semantic,
            failureReason = if (changed) null else "Screen unchanged after tapping ${target.label}"
        )
        val note = if (changed) "" else " [UNVERIFIED: Screen did not change after recovery]"
        return AutomationActionResult(
            success = true,
            message = "Tapped \"${target.label}\".$note\n$semantic\n[RAW_UI_TREE]\n$updatedMap",
            taskState = if (changed) AgentTaskState.VERIFYING else AgentTaskState.RECOVERING,
            verified = changed,
            screenChanged = changed,
            semanticSummary = semantic,
            stepLog = log
        )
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
        val qTokens = normQuery.split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
        val wantsProfile = qLow.contains("profile") || qLow.contains("photo") || qLow.contains("dp") || qLow.contains("avatar")
        val wantsSearch = qLow.contains("search")
        val wantsThreeDot = THREE_DOT_KEYWORDS.any { qLow.contains(it) } || qLow == "dots"

        val scored = indexedElements.values.mapNotNull { el ->
            val lLow = el.label.lowercase()
            val normLabel = ZenithAccessibilityService.normalizePhonetic(el.label)
            val lTokens = normLabel.split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()

            val wantsVoice = qLow.contains("voice") || qLow.contains("mic") || qLow.contains("speak") || qLow.contains("dictat")
            if (wantsSearch && !wantsVoice && (lLow.contains("voice") || lLow.contains("mic") || lLow.contains("speak") || lLow.contains("dictat") || lLow.contains("audio"))) return@mapNotNull null
            if (!wantsThreeDot && el.role == "3-DOT") return@mapNotNull null

            var score = when {
                wantsThreeDot && el.role == "3-DOT" -> 0.98
                else -> ZenithAccessibilityService.phoneticMatchScore(query, normQuery, el.label)
            }
            if (score < 0.54) return@mapNotNull null

            // Pure mathematical token-coverage ratio (zero hardcoded word lists, works in ALL languages & apps):
            // Exact full-label match always beats labels carrying extra unmatched qualifier tokens.
            if (lLow == qLow || normLabel == normQuery) {
                score += 0.40
            } else if (qTokens.isNotEmpty() && lTokens.isNotEmpty()) {
                val overlap = qTokens.intersect(lTokens).size.toDouble()
                val coverage = overlap / maxOf(qTokens.size, lTokens.size).toDouble()
                val extraTokens = (lTokens.size - qTokens.size).coerceAtLeast(0)
                score += (coverage - 0.5) * 0.30
                if (!wantsSearch && extraTokens > 0) {
                    score -= (extraTokens.coerceAtMost(3) * 0.14)
                }
            }

            if (el.isAvatar && !wantsProfile) score -= 0.70
            else if (el.isAvatar && wantsProfile) score += 0.25
            else if (wantsSearch && el.isEditable) score += 0.25
            else if (!wantsSearch && !wantsThreeDot && el.isEditable) score -= 0.30
            else if (el.role in setOf("TAP", "TAP/HOLD", "BTN", "FAB", "3-DOT", "TOGGLE")) score += 0.08

            if (score >= 0.56) el to score else null
        }.sortedByDescending { it.second }

        val best = scored.firstOrNull()
            ?: return AutomationActionResult(
                false,
                message = "Screen par \"$query\" nahi mila.\n${buildUniversalScreenMap(svc)}"
            )

        val el = best.first
        val safety = AutomationSafetyGate.assessAction(if (longClick) "long_press" else "tap_text", el.label)
        if (safety.verdict != SafetyVerdict.ALLOW) {
            val log = recordStep(
                AgentTaskState.BLOCKED, "Interact with ${el.label}", el.label, "tap_text($query)",
                "Blocked by safety gate", safety.reason, false, "", safety.reason
            )
            return AutomationActionResult(
                success = false,
                message = safety.reason,
                taskState = AgentTaskState.BLOCKED,
                verified = false,
                stepLog = log
            )
        }

        val before = quickUiFingerprint(svc)
        val ok = performHybridClick(svc, el.rect, el.label, longClick = longClick)
        if (!ok) return AutomationActionResult(false, message = "Found \"${el.label}\" but click failed.")

        val isMenuTrigger = longClick || el.role == "3-DOT"
        var changed = waitForUiTransition(svc, before, minWaitMs = if (isMenuTrigger) 220L else 110L, maxWaitMs = if (isMenuTrigger) 520L else 320L)
        if (!changed && !longClick) {
            performDirectCoordinateTap(svc, el.rect, longClick = false)
            changed = waitForUiTransition(svc, before, minWaitMs = 150L, maxWaitMs = 380L)
        }
        if (!changed && !longClick) {
            svc.findAndTapSmart(query, preferProfile = wantsProfile)
            changed = waitForUiTransition(svc, before, minWaitMs = 150L, maxWaitMs = 360L)
        }

        val updatedMap = buildUniversalScreenMap(svc)
        val pkg = getActiveWindowRoot(svc)?.packageName?.toString().orEmpty()
        val semantic = SemanticScreenInterpreter.buildSemanticHeader(pkg, updatedMap)
        val verb = if (longClick) "Selected" else "Tapped"
        val note = if (changed) "" else " [UNVERIFIED: Screen did not change]"
        val log = recordStep(
            state = if (changed) AgentTaskState.VERIFYING else AgentTaskState.RECOVERING,
            objective = "$verb $query",
            target = el.label,
            action = "tap_text($query)",
            execResult = "$verb ${el.label}",
            verifyResult = if (changed) "Screen updated" else "Screen unchanged",
            changed = changed,
            screenSummary = semantic,
            failureReason = if (changed) null else "Screen unchanged after interacting with ${el.label}"
        )
        return AutomationActionResult(
            success = true,
            message = "$verb \"${el.label}\".$note\n$semantic\n[RAW_UI_TREE]\n$updatedMap",
            taskState = if (changed) AgentTaskState.VERIFYING else AgentTaskState.RECOVERING,
            verified = changed,
            screenChanged = changed,
            semanticSummary = semantic,
            stepLog = log
        )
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
        submit: Boolean,
        clearOnly: Boolean = false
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

        // ACTION_SET_TEXT ALWAYS cleanly replaces/overwrites any existing text (no Select-All needed!)
        val finalText = if (clearOnly) "" else text
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, finalText)
        }
        var typedOk = runCatching { editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)

        if (!typedOk && finalText.isNotEmpty()) {
            typedOk = runCatching {
                val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ZENITH_INPUT", finalText))
                editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                editNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }.getOrDefault(false)
        }

        if (!typedOk) {
            return AutomationActionResult(false, message = "Text input box mein likha nahi ja saka.\n${buildUniversalScreenMap(svc)}")
        }

        if (clearOnly) {
            delay(70L)
            return AutomationActionResult(true, message = "Cleared text field.\n${buildUniversalScreenMap(svc)}")
        }

        if (!submit) {
            delay(80L)
            return AutomationActionResult(true, message = "Replaced/Typed \"$finalText\" (not sent).\n${buildUniversalScreenMap(svc)}")
        }

        var waited = 0L
        while (waited < 220L) {
            delay(55L)
            waited += 55L
            if (getActiveWindowRoot(svc)?.let { findExplicitSendButton(it) } != null) break
        }

        val (sentOk, sendMsg) = submitActiveInputVerified(svc, editNode, finalText)
        delay(130L)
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
            "UP" -> arrayOf(w * 0.5f, h * 0.22f, w * 0.5f, h * 0.82f)
            "LEFT" -> arrayOf(w * 0.85f, h * 0.5f, w * 0.15f, h * 0.5f)
            "RIGHT" -> arrayOf(w * 0.15f, h * 0.5f, w * 0.85f, h * 0.5f)
            else -> arrayOf(w * 0.5f, h * 0.80f, w * 0.5f, h * 0.16f)
        }
        val path = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 175L))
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

        var unchangedStreak = 0
        for (i in 0..maxSwipes) {
            val tap = tapByText(svc, clean)
            if (tap.success) return tap
            if (i < maxSwipes) {
                val beforeFp = quickUiFingerprint(svc)
                val sw = performUniversalScroll(svc, direction)
                if (!sw.success) return sw
                val moved = waitForUiTransition(svc, beforeFp, minWaitMs = 110L, maxWaitMs = 240L)
                if (!moved) {
                    unchangedStreak++
                    if (unchangedStreak >= 2) {
                        return AutomationActionResult(
                            false,
                            message = "List ke end tak scroll kar liya, \"$clean\" nahi mila.\n${buildUniversalScreenMap(svc)}"
                        )
                    }
                } else {
                    unchangedStreak = 0
                }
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
