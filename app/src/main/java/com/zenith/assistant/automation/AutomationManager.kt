package com.zenith.assistant.automation

import android.content.Context
import android.os.Build
import com.zenith.assistant.data.SettingsRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

interface AutomationGateway {
    suspend fun getPermissionStatus(): AutomationPermissionStatus
    suspend fun listInstalledApps(query: String): List<InstalledAppInfo>
    suspend fun openApp(nameOrPackage: String): AutomationActionResult
    suspend fun performGlobalAction(action: GlobalActionType): AutomationActionResult
    suspend fun readCurrentScreen(): Pair<AutomationActionResult, List<String>>
    suspend fun clickScreenElement(textQuery: String): AutomationActionResult
    suspend fun listActiveNotifications(): Pair<AutomationActionResult, List<ActiveNotificationItem>>
    suspend fun dismissNotification(key: String): AutomationActionResult
    suspend fun setAlarm(hour: Int, minute: Int, label: String): AutomationActionResult
    suspend fun setTimer(seconds: Int, label: String): AutomationActionResult
    suspend fun openDeviceSettings(section: String): AutomationActionResult
    suspend fun scrollScreen(direction: String): AutomationActionResult
    suspend fun typeIntoFocused(text: String, submit: Boolean = false): AutomationActionResult
    suspend fun inspectScreen(): Pair<AutomationActionResult, JSONArray>
    suspend fun seeScreen(): Pair<AutomationActionResult, JSONObject>
    suspend fun tapElementId(id: Int): AutomationActionResult
    suspend fun findAndTapSmart(target: String, preferProfile: Boolean = false): AutomationActionResult
    suspend fun scrollUntilFound(target: String, direction: String = "DOWN", maxSwipes: Int = 5, tapWhenFound: Boolean = true): AutomationActionResult
    suspend fun longPressElementId(id: Int, durationMs: Long = 800L): AutomationActionResult
    suspend fun doubleTapElementId(id: Int): AutomationActionResult
    suspend fun swipeElementId(id: Int, direction: String): AutomationActionResult
    suspend fun dragBetweenIds(fromId: Int, toId: Int): AutomationActionResult
    suspend fun typeIntoElementId(id: Int, text: String, submit: Boolean = false): AutomationActionResult
    suspend fun clearFocusedTextField(): AutomationActionResult
    suspend fun swipeScreen(direction: String): AutomationActionResult
    suspend fun tapCoordinates(x: Int, y: Int): AutomationActionResult
    suspend fun waitSeconds(seconds: Double): AutomationActionResult
    suspend fun runBackgroundUiTask(targetType: String, targetName: String, clickText: String, delayMs: Long, returnToZenith: Boolean): AutomationActionResult
}

class AutomationManager(
    private val appContext: Context,
    private val settingsRepository: SettingsRepository,
    private val appController: AndroidAppController = AndroidAppController(appContext)
) : AutomationGateway {

    override suspend fun getPermissionStatus(): AutomationPermissionStatus {
        val master = settingsRepository.settingsFlow.first().automationEnabled
        val canInstall = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else true
        return AutomationPermissionStatus(
            automationMasterEnabled = master,
            accessibilityServiceRunning = ZenithAccessibilityService.isConnected(),
            notificationListenerRunning = ZenithNotificationListenerService.isConnected(),
            canInstallPackages = canInstall
        )
    }

    private suspend fun requireMasterEnabled(): AutomationActionResult? {
        val enabled = settingsRepository.settingsFlow.first().automationEnabled
        return if (!enabled) {
            AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "Android Automation is currently turned OFF in ZENITH Automation Hub / Settings."
            )
        } else null
    }

    override suspend fun listInstalledApps(query: String): List<InstalledAppInfo> {
        return appController.listLaunchableApps(query)
    }

    override suspend fun openApp(nameOrPackage: String): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        return appController.launchApp(nameOrPackage)
    }

    override suspend fun performGlobalAction(action: GlobalActionType): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "ZENITH Accessibility Service is not enabled. Enable it in Android Accessibility Settings first."
            )
        return service.executeGlobalAction(action)
    }

    override suspend fun readCurrentScreen(): Pair<AutomationActionResult, List<String>> {
        requireMasterEnabled()?.let { return it to emptyList() }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "ZENITH Accessibility Service is not enabled. Enable it in Android Accessibility Settings to read screen content."
            ) to emptyList()
        val lines = service.readVisibleScreenText()
        return AutomationActionResult(true, message = "Read ${lines.size} visible text element(s) from the active window.") to lines
    }

    override suspend fun clickScreenElement(textQuery: String): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "ZENITH Accessibility Service is not enabled. Enable it in Android Accessibility Settings to tap UI elements."
            )
        return service.clickElementByText(textQuery)
    }

    override suspend fun listActiveNotifications(): Pair<AutomationActionResult, List<ActiveNotificationItem>> {
        requireMasterEnabled()?.let { return it to emptyList() }
        val service = ZenithNotificationListenerService.instance
            ?: return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "ZENITH Notification Access is not enabled. Enable it in Android Notification Access Settings."
            ) to emptyList()
        val items = service.getCurrentNotifications()
        return AutomationActionResult(true, message = "Found ${items.size} active notification(s).") to items
    }

    override suspend fun dismissNotification(key: String): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithNotificationListenerService.instance
            ?: return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "ZENITH Notification Access is not enabled."
            )
        val ok = service.dismissByKey(key)
        return if (ok) {
            AutomationActionResult(true, message = "Dismissed notification.")
        } else {
            AutomationActionResult(false, message = "Could not dismiss notification with key '$key'.")
        }
    }

    override suspend fun setAlarm(hour: Int, minute: Int, label: String): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        return appController.setAlarm(hour, minute, label)
    }

    override suspend fun setTimer(seconds: Int, label: String): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        return appController.setTimer(seconds, label)
    }

    override suspend fun openDeviceSettings(section: String): AutomationActionResult {
        return appController.openDeviceSettings(section)
    }

    override suspend fun scrollScreen(direction: String): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.scrollScreen(!direction.equals("UP", ignoreCase = true))
    }

    override suspend fun typeIntoFocused(text: String, submit: Boolean): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.typeTextSmart(text, submit)
    }

    override suspend fun inspectScreen(): Pair<AutomationActionResult, JSONArray> {
        requireMasterEnabled()?.let { return it to JSONArray() }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.") to JSONArray()
        return service.inspectActiveScreen()
    }

    override suspend fun seeScreen(): Pair<AutomationActionResult, JSONObject> {
        requireMasterEnabled()?.let { return it to JSONObject() }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.") to JSONObject()
        return service.seeScreenNumbered()
    }

    override suspend fun tapElementId(id: Int): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.tapElementById(id)
    }

    override suspend fun findAndTapSmart(target: String, preferProfile: Boolean): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.findAndTapSmart(target, preferProfile)
    }

    override suspend fun scrollUntilFound(target: String, direction: String, maxSwipes: Int, tapWhenFound: Boolean): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.scrollUntilFound(target, direction, maxSwipes, tapWhenFound)
    }

    override suspend fun longPressElementId(id: Int, durationMs: Long): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.longPressElementById(id, durationMs)
    }

    override suspend fun doubleTapElementId(id: Int): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.doubleTapElementById(id)
    }

    override suspend fun swipeElementId(id: Int, direction: String): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.swipeElementById(id, direction)
    }

    override suspend fun dragBetweenIds(fromId: Int, toId: Int): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.dragBetweenElementIds(fromId, toId)
    }

    override suspend fun typeIntoElementId(id: Int, text: String, submit: Boolean): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.typeIntoElementById(id, text, submit)
    }

    override suspend fun clearFocusedTextField(): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.clearFocusedText()
    }

    override suspend fun swipeScreen(direction: String): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.performSwipe(direction)
    }

    override suspend fun tapCoordinates(x: Int, y: Int): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is not enabled.")
        return service.performTapCoordinates(x.toFloat(), y.toFloat())
    }

    override suspend fun waitSeconds(seconds: Double): AutomationActionResult {
        val ms = (seconds.coerceIn(0.3, 5.0) * 1000.0).toLong()
        delay(ms)
        return AutomationActionResult(true, message = "Waited ${seconds}s for UI to settle.")
    }

    override suspend fun runBackgroundUiTask(
        targetType: String,
        targetName: String,
        clickText: String,
        delayMs: Long,
        returnToZenith: Boolean
    ): AutomationActionResult {
        requireMasterEnabled()?.let { return it }
        val service = ZenithAccessibilityService.instance
            ?: return AutomationActionResult(false, requiresPermission = true, message = "ZENITH Accessibility Service is required for multi-step UI tasks.")

        val openRes = if (targetType.equals("SETTINGS", ignoreCase = true)) {
            appController.openDeviceSettings(targetName)
        } else {
            appController.launchApp(targetName)
        }
        if (!openRes.success) return openRes

        delay(delayMs.coerceIn(700L, 4000L))
        var clickRes = service.clickElementByText(clickText)
        if (!clickRes.success) {
            service.scrollScreen(forward = true)
            delay(600L)
            clickRes = service.clickElementByText(clickText)
        }

        if (returnToZenith) {
            delay(450L)
            appController.launchApp(appContext.packageName)
        }
        return clickRes
    }
}