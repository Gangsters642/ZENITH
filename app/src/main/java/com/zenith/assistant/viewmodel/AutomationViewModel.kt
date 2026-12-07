package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.automation.ActiveNotificationItem
import com.zenith.assistant.automation.AutomationManager
import com.zenith.assistant.automation.AutomationPermissionStatus
import com.zenith.assistant.data.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AutomationHubUiState(
    val permissions: AutomationPermissionStatus = AutomationPermissionStatus(
        automationMasterEnabled = true,
        accessibilityServiceRunning = false,
        notificationListenerRunning = false,
        canInstallPackages = false
    ),
    val installedAppCount: Int = 0,
    val activeNotifications: List<ActiveNotificationItem> = emptyList(),
    val statusBanner: String? = null
)

class AutomationViewModel(
    private val automationManager: AutomationManager,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(AutomationHubUiState())
    val uiState: StateFlow<AutomationHubUiState> = _uiState.asStateFlow()

    init {
        refreshLiveStatus()
    }

    fun refreshLiveStatus() {
        viewModelScope.launch {
            val perms = automationManager.getPermissionStatus()
            val appCount = runCatching { automationManager.listInstalledApps("").size }.getOrDefault(0)
            val notifs = if (perms.notificationListenerRunning && perms.automationMasterEnabled) {
                automationManager.listActiveNotifications().second
            } else emptyList()

            _uiState.update {
                it.copy(
                    permissions = perms,
                    installedAppCount = appCount,
                    activeNotifications = notifs
                )
            }
        }
    }

    fun setAutomationMasterEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateSettings { it.copy(automationEnabled = enabled) }
            refreshLiveStatus()
            _uiState.update {
                it.copy(
                    statusBanner = if (enabled) "Android Automation enabled for ZENITH Brain."
                    else "Android Automation paused. Brain automation tools will report disabled."
                )
            }
        }
    }

    fun openAccessibilitySettings() {
        viewModelScope.launch {
            val res = automationManager.openDeviceSettings("ACCESSIBILITY")
            _uiState.update { it.copy(statusBanner = res.message) }
        }
    }

    fun openNotificationAccessSettings() {
        viewModelScope.launch {
            val res = automationManager.openDeviceSettings("NOTIFICATIONS")
            _uiState.update { it.copy(statusBanner = res.message) }
        }
    }

    fun dismissNotification(key: String) {
        viewModelScope.launch {
            val res = automationManager.dismissNotification(key)
            _uiState.update { it.copy(statusBanner = res.message) }
            refreshLiveStatus()
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }
}
