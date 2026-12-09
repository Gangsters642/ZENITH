package com.zenith.assistant.voice

import android.content.Context
import com.zenith.assistant.automation.AutomationActionResult
import com.zenith.assistant.data.SettingsRepository

interface WakeWordGateway {
    suspend fun setWakeWordEnabled(enabled: Boolean): AutomationActionResult
    suspend fun setContinuousVoiceMode(enabled: Boolean): AutomationActionResult
    fun isServiceRunning(): Boolean
}

class WakeWordController(
    private val appContext: Context,
    private val settingsRepository: SettingsRepository
) : WakeWordGateway {

    override suspend fun setWakeWordEnabled(enabled: Boolean): AutomationActionResult {
        return if (enabled) {
            val started = ZenithWakeWordService.start(appContext)
            if (started) {
                settingsRepository.updateSettings { it.copy(wakeWordEnabled = true) }
                AutomationActionResult(true, message = "Hands-free 'Hey Zenith' wake-word service is now ACTIVE.")
            } else {
                AutomationActionResult(
                    success = false,
                    requiresPermission = true,
                    message = "Microphone permission (RECORD_AUDIO) is required before enabling 'Hey Zenith' wake-word."
                )
            }
        } else {
            ZenithWakeWordService.stop(appContext)
            settingsRepository.updateSettings { it.copy(wakeWordEnabled = false) }
            AutomationActionResult(true, message = "Hands-free 'Hey Zenith' wake-word service stopped.")
        }
    }

    override suspend fun setContinuousVoiceMode(enabled: Boolean): AutomationActionResult {
        settingsRepository.updateSettings { it.copy(continuousVoiceMode = enabled) }
        return AutomationActionResult(
            true,
            message = "Continuous hands-free voice conversation is now ${if (enabled) "ON" else "OFF"}."
        )
    }

    override fun isServiceRunning(): Boolean = ZenithWakeWordService.isRunning.value
}
