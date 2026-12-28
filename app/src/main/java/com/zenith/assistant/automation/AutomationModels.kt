package com.zenith.assistant.automation

data class InstalledAppInfo(
    val appName: String,
    val packageName: String
)

data class ActiveNotificationItem(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val postTime: Long
)

data class AutomationPermissionStatus(
    val automationMasterEnabled: Boolean,
    val accessibilityServiceRunning: Boolean,
    val notificationListenerRunning: Boolean,
    val canInstallPackages: Boolean
)

enum class GlobalActionType(val label: String) {
    HOME("Home"),
    BACK("Back"),
    RECENTS("Recent Apps"),
    NOTIFICATIONS("Notifications Shade"),
    QUICK_SETTINGS("Quick Settings"),
    LOCK_SCREEN("Lock Screen")
}

data class AutomationActionResult(
    val success: Boolean,
    val requiresPermission: Boolean = false,
    val message: String,
    val details: String = "",
    val taskState: AgentTaskState = if (success) AgentTaskState.EXECUTING else AgentTaskState.FAILED,
    val verified: Boolean = success,
    val screenChanged: Boolean = false,
    val semanticSummary: String = "",
    val stepLog: AgentStepLog? = null
)

enum class AgentTaskState {
    RECEIVED,
    OBSERVING,
    PLANNING,
    EXECUTING,
    VERIFYING,
    RECOVERING,
    COMPLETED,
    BLOCKED,
    FAILED,
    CANCELLED
}

enum class SafetyVerdict {
    ALLOW,
    REQUIRE_CONFIRMATION,
    BLOCK
}

data class SafetyAssessment(
    val verdict: SafetyVerdict,
    val reason: String = ""
)

data class AgentStepLog(
    val stepNumber: Int,
    val taskState: AgentTaskState,
    val objective: String,
    val selectedTarget: String,
    val actionDispatched: String,
    val executionResult: String,
    val verificationResult: String,
    val screenChanged: Boolean,
    val newScreenSummary: String,
    val failureReason: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Pre-execution Safety Gate (adapted from open-skydive safety rails for Android).
 * Permits read-only inspection and navigation freely while guarding irreversible or sensitive actions.
 */
object AutomationSafetyGate {

    private val SENSITIVE_PACKAGES = listOf(
        "1password", "bitwarden", "keepass", "lastpass", "dashlane",
        "authenticator", "easypaisa", "jazzcash", "sadapay", "nayapay",
        "hblmobile", "meezanbank", "ubldigital", "alfalah", "paytm", "phonepe",
        "google.android.apps.walletnfcrel"
    )

    private val IRREVERSIBLE_TARGET_KEYWORDS = listOf(
        "factory reset", "erase all", "format sd", "delete account",
        "deactivate account", "uninstall", "transfer money", "send money",
        "pay now", "confirm payment", "purchase", "place order"
    )

    private val MUTATING_COMMS_KEYWORDS = listOf(
        "send", "submit", "post", "publish", "delete", "clear chat", "block", "بھیجیں", "भेजें"
    )

    fun assessPackage(pkg: String): SafetyAssessment {
        val low = pkg.lowercase()
        if (SENSITIVE_PACKAGES.any { low.contains(it) }) {
            return SafetyAssessment(
                verdict = SafetyVerdict.BLOCK,
                reason = "Privacy Guard: Sensitive financial or credential app ($pkg) is protected."
            )
        }
        return SafetyAssessment(SafetyVerdict.ALLOW)
    }

    fun assessAction(
        action: String,
        targetLabel: String,
        textInput: String = "",
        submit: Boolean = false,
        userExplicitlyConfirmed: Boolean = false
    ): SafetyAssessment {
        val act = action.trim().lowercase()
        if (act in setOf("observe", "open_app", "open_settings", "return_to_zenith", "return_home_app", "back", "home", "recents", "scroll", "find_scroll", "wait", "close_bar")) {
            return SafetyAssessment(SafetyVerdict.ALLOW)
        }

        val combined = "$targetLabel $textInput".lowercase().trim()
        if (IRREVERSIBLE_TARGET_KEYWORDS.any { combined.contains(it) } && !userExplicitlyConfirmed) {
            return SafetyAssessment(
                verdict = SafetyVerdict.REQUIRE_CONFIRMATION,
                reason = "Confirmation required before performing irreversible action on \"$targetLabel\"."
            )
        }

        if ((act == "tap" || act == "tap_text") &&
            MUTATING_COMMS_KEYWORDS.any { combined == it || combined.startsWith("$it ") } &&
            !userExplicitlyConfirmed
        ) {
            return SafetyAssessment(
                verdict = SafetyVerdict.REQUIRE_CONFIRMATION,
                reason = "Confirmation required before executing \"$targetLabel\"."
            )
        }

        if (act == "type" && submit && textInput.isNotBlank()) {
            val isSearch = combined.contains("search") || targetLabel.lowercase().contains("search")
            if (!isSearch && !userExplicitlyConfirmed) {
                return SafetyAssessment(
                    verdict = SafetyVerdict.REQUIRE_CONFIRMATION,
                    reason = "Confirmation required before submitting text \"$textInput\"."
                )
            }
        }

        return SafetyAssessment(SafetyVerdict.ALLOW)
    }
}

/**
 * Converts raw accessibility node maps into concise semantic screen context
 * so the planner knows the current App, Screen state, and key interactive targets.
 */
object SemanticScreenInterpreter {

    fun friendlyAppName(pkg: String): String {
        val low = pkg.lowercase()
        return when {
            low.contains("whatsapp") -> "WhatsApp"
            low.contains("youtube") -> "YouTube"
            low == "com.android.settings" || low.contains(".settings") -> "Android Settings"
            low.contains("contacts") -> "Contacts"
            low.contains("gallery") || low.contains("photos") || low.contains("media") -> "Gallery"
            low.contains("chrome") -> "Chrome"
            low.contains("systemui") -> "System Shade"
            low.isBlank() -> "Unknown App"
            else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    fun inferScreenName(pkg: String, rawMap: String): String {
        val lines = rawMap.lines()
        val topLine = lines.firstOrNull { it.startsWith("TOP:") }?.removePrefix("TOP:")?.trim().orEmpty()
        val mainLine = lines.firstOrNull { it.startsWith("MAIN:") }?.removePrefix("MAIN:")?.trim().orEmpty()
        val allText = "$topLine $mainLine".lowercase()
        val lowPkg = pkg.lowercase()

        return when {
            lowPkg.contains("whatsapp") -> when {
                allText.contains("storage and data") && (allText.contains("manage storage") || allText.contains("network usage")) -> "WhatsApp > Storage and data"
                allText.contains("account") && allText.contains("privacy") && allText.contains("chats") && allText.contains("storage and data") -> "WhatsApp > Settings"
                allText.contains("new group") && allText.contains("settings") && !allText.contains("search") -> "WhatsApp > Overflow Menu"
                allText.contains("more options") || allText.contains("chats") -> "WhatsApp > Chats"
                else -> "WhatsApp Screen"
            }
            lowPkg.contains("settings") -> {
                val heading = Regex("\\[\\d+\\]([^<\\|]+)").find(topLine)?.groupValues?.getOrNull(1)?.trim()
                    ?: Regex("\\[\\d+\\]([^<\\|]+)").find(mainLine)?.groupValues?.getOrNull(1)?.trim()
                if (!heading.isNullOrBlank() && !heading.equals("Navigate up", ignoreCase = true)) {
                    "Android Settings > $heading"
                } else {
                    "Android Settings"
                }
            }
            lowPkg.contains("contacts") -> "Contacts"
            lowPkg.contains("gallery") || lowPkg.contains("photos") -> "Gallery"
            else -> friendlyAppName(pkg)
        }
    }

    fun buildSemanticHeader(pkg: String, rawMap: String): String {
        val appName = friendlyAppName(pkg)
        val screenName = inferScreenName(pkg, rawMap)
        val targets = Regex("\\[(\\d+)\\]([^<\\|]+)<(TAP|TAP/HOLD|BTN|3-DOT|INPUT|TOGGLE|FAB)>")
            .findAll(rawMap)
            .map { "[${it.groupValues[1]}] ${it.groupValues[2].trim()}" }
            .distinct()
            .take(10)
            .joinToString(", ")

        return buildString {
            append("App: ").append(appName).append(" (").append(pkg.ifBlank { "unknown" }).append(")\n")
            append("Screen: ").append(screenName)
            if (targets.isNotBlank()) {
                append("\nKey Targets: ").append(targets)
            }
        }
    }
}
