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
    val details: String = ""
)
