package com.zenith.assistant

import com.zenith.assistant.automation.ActiveNotificationItem
import com.zenith.assistant.automation.AutomationActionResult
import com.zenith.assistant.automation.AutomationGateway
import com.zenith.assistant.automation.AutomationPermissionStatus
import com.zenith.assistant.automation.GlobalActionType
import com.zenith.assistant.automation.InstalledAppInfo
import com.zenith.assistant.brain.tools.ToolExecutionContext
import com.zenith.assistant.brain.tools.ToolExecutionStatus
import com.zenith.assistant.brain.tools.ZenithAppToolsRegistrar
import com.zenith.assistant.brain.tools.ZenithToolRegistry
import com.zenith.assistant.data.local.MemoryDao
import com.zenith.assistant.data.local.MemoryEntity
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.memory.MemoryManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4AutomationTest {

    private class EmptyMemoryDao : MemoryDao {
        private val f = MutableStateFlow<List<MemoryEntity>>(emptyList())
        override fun observeAllMemories(): Flow<List<MemoryEntity>> = f
        override fun observeMemoryCount(): Flow<Int> = f.map { it.size }
        override suspend fun getAllMemories(): List<MemoryEntity> = emptyList()
        override suspend fun getMemoryById(id: String): MemoryEntity? = null
        override suspend fun getMemoriesByCategory(category: MemoryCategory): List<MemoryEntity> = emptyList()
        override suspend fun getRecentMemories(limit: Int): List<MemoryEntity> = emptyList()
        override suspend fun getImportantMemories(minImportance: Int, limit: Int): List<MemoryEntity> = emptyList()
        override suspend fun searchMemories(query: String): List<MemoryEntity> = emptyList()
        override suspend fun insertMemory(memory: MemoryEntity) {}
        override suspend fun updateMemory(memory: MemoryEntity) {}
        override suspend fun deleteMemoryById(id: String) {}
        override suspend fun clearAllMemories() {}
    }

    private class FakeAutomationGateway(
        var accessibilityOn: Boolean = false,
        var notificationsOn: Boolean = false
    ) : AutomationGateway {
        override suspend fun getPermissionStatus() = AutomationPermissionStatus(
            automationMasterEnabled = true,
            accessibilityServiceRunning = accessibilityOn,
            notificationListenerRunning = notificationsOn,
            canInstallPackages = true
        )
        override suspend fun listInstalledApps(query: String) = listOf(
            InstalledAppInfo("YouTube", "com.google.android.youtube"),
            InstalledAppInfo("WhatsApp", "com.whatsapp")
        ).filter { query.isBlank() || it.appName.contains(query, ignoreCase = true) }

        override suspend fun openApp(nameOrPackage: String) =
            AutomationActionResult(true, message = "Opened $nameOrPackage.")

        override suspend fun performGlobalAction(action: GlobalActionType) =
            if (accessibilityOn) AutomationActionResult(true, message = "Executed ${action.label}.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility not enabled.")

        override suspend fun readCurrentScreen() =
            if (accessibilityOn) AutomationActionResult(true, message = "Read 2 elements.") to listOf("Home", "Search")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility not enabled.") to emptyList()

        override suspend fun clickScreenElement(textQuery: String) =
            if (accessibilityOn) AutomationActionResult(true, message = "Clicked $textQuery.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility not enabled.")

        override suspend fun listActiveNotifications() =
            if (notificationsOn) AutomationActionResult(true, message = "Found 1 notification.") to listOf(
                ActiveNotificationItem("k1", "com.whatsapp", "Ali", "Salam!", 1000L)
            )
            else AutomationActionResult(false, requiresPermission = true, message = "Notification access not enabled.") to emptyList()

        override suspend fun dismissNotification(key: String) =
            if (notificationsOn) AutomationActionResult(true, message = "Dismissed $key.")
            else AutomationActionResult(false, requiresPermission = true, message = "Notification access not enabled.")

        override suspend fun setAlarm(hour: Int, minute: Int, label: String) =
            AutomationActionResult(true, message = "Alarm set for $hour:$minute.")

        override suspend fun setTimer(seconds: Int, label: String) =
            AutomationActionResult(true, message = "Timer set for ${seconds}s.")

        override suspend fun openDeviceSettings(section: String) =
            AutomationActionResult(true, message = "Opened $section settings.")
        override suspend fun scrollScreen(direction: String) =
            if (accessibilityOn) AutomationActionResult(true, message = "Scrolled $direction.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun typeIntoFocused(text: String, submit: Boolean) =
            if (accessibilityOn) AutomationActionResult(true, message = "Typed text.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun inspectScreen() =
            if (accessibilityOn) AutomationActionResult(true, message = "Inspected.") to JSONArray()
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.") to JSONArray()
        override suspend fun seeScreen() =
            if (accessibilityOn) AutomationActionResult(true, message = "Read screen.") to JSONObject().put("screenMap", "[1] Ali [TAP]")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.") to JSONObject()
        override suspend fun tapElementId(id: Int) =
            if (accessibilityOn) AutomationActionResult(true, message = "Tapped [$id].")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun scrollUntilFound(target: String, direction: String, maxSwipes: Int, tapWhenFound: Boolean) =
            if (accessibilityOn) AutomationActionResult(true, message = "Found $target.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun findAndTapSmart(target: String, preferProfile: Boolean) =
            if (accessibilityOn) AutomationActionResult(true, message = "Tapped $target.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun longPressElementId(id: Int, durationMs: Long) =
            if (accessibilityOn) AutomationActionResult(true, message = "Long-pressed [$id].")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun doubleTapElementId(id: Int) =
            if (accessibilityOn) AutomationActionResult(true, message = "Double-tapped [$id].")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun swipeElementId(id: Int, direction: String) =
            if (accessibilityOn) AutomationActionResult(true, message = "Swiped [$id] $direction.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun dragBetweenIds(fromId: Int, toId: Int) =
            if (accessibilityOn) AutomationActionResult(true, message = "Dragged [$fromId]->[$toId].")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun typeIntoElementId(id: Int, text: String, submit: Boolean) =
            if (accessibilityOn) AutomationActionResult(true, message = "Typed into [$id].")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun clearFocusedTextField() =
            if (accessibilityOn) AutomationActionResult(true, message = "Cleared.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun swipeScreen(direction: String) =
            if (accessibilityOn) AutomationActionResult(true, message = "Swiped $direction.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun tapCoordinates(x: Int, y: Int) =
            if (accessibilityOn) AutomationActionResult(true, message = "Tapped ($x,$y).")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
        override suspend fun waitSeconds(seconds: Double) =
            AutomationActionResult(true, message = "Waited.")
        override suspend fun runBackgroundUiTask(targetType: String, targetName: String, clickText: String, delayMs: Long, returnToZenith: Boolean) =
            if (accessibilityOn) AutomationActionResult(true, message = "Clicked $clickText and returned.")
            else AutomationActionResult(false, requiresPermission = true, message = "Accessibility required.")
    }

    @Test
    fun automationToolsEnforcePermissionsHonestlyAndExecuteWhenGranted() = runTest {
        val fakeAuto = FakeAutomationGateway(accessibilityOn = false, notificationsOn = false)
        val registry = ZenithToolRegistry()
        ZenithAppToolsRegistrar.registerAll(
            registry = registry,
            memoryManager = MemoryManager(EmptyMemoryDao()),
            automationGateway = fakeAuto
        )

        val ctx = ToolExecutionContext()

        // 1. Without OS permissions, Accessibility & Notification tools must report REQUIRES_PERMISSION_OR_CONFIRMATION
        val blockedBack = registry.execute("perform_global_action", JSONObject("""{"action":"BACK"}"""), ctx)
        assertEquals(ToolExecutionStatus.REQUIRES_PERMISSION_OR_CONFIRMATION, blockedBack.status)

        val blockedNotif = registry.execute("list_active_notifications", JSONObject(), ctx)
        assertEquals(ToolExecutionStatus.REQUIRES_PERMISSION_OR_CONFIRMATION, blockedNotif.status)

        // 2. App launching & Alarms work without Accessibility Service
        val launchRes = registry.execute("open_android_app", JSONObject("""{"appNameOrPackage":"YouTube"}"""), ctx)
        assertEquals(ToolExecutionStatus.COMPLETED, launchRes.status)

        val timerRes = registry.execute("set_timer", JSONObject("""{"seconds":300,"label":"Tea"}"""), ctx)
        assertEquals(ToolExecutionStatus.COMPLETED, timerRes.status)

        // 3. Once user grants Accessibility & Notification Access, tools execute and return real data
        fakeAuto.accessibilityOn = true
        fakeAuto.notificationsOn = true

        val okRead = registry.execute("read_current_screen", JSONObject(), ctx)
        assertEquals(ToolExecutionStatus.COMPLETED, okRead.status)
        assertTrue(okRead.dataJson.contains("Search"))

        val okNotif = registry.execute("list_active_notifications", JSONObject(), ctx)
        assertEquals(ToolExecutionStatus.COMPLETED, okNotif.status)
        assertTrue(okNotif.dataJson.contains("Ali"))
    }
}
