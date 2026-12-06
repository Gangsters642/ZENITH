package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AIProviderType
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.VoiceOrbState
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalTime

data class HomeUiState(
    val greeting: String = "Welcome back",
    val aiStatusText: String = "Online • Mock Mode",
    val orbState: VoiceOrbState = VoiceOrbState.IDLE,
    val memoryCount: Int = 0,
    val settings: AppSettings = AppSettings()
)

class HomeViewModel(
    settingsRepository: SettingsRepository,
    memoryManager: MemoryManager,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    val uiState: StateFlow<HomeUiState> = combine(
        settingsRepository.settingsFlow,
        ttsManager.isSpeaking,
        memoryManager.observeMemoryCount()
    ) { settings, isSpeaking, memCount ->
        val statusLabel = when (settings.providerType) {
            AIProviderType.MOCK -> "Offline • Mock Mode"
            AIProviderType.DEEPSEEK -> if (settings.isDeepSeekConfigured()) {
                "Online • DeepSeek (${settings.modelName})"
            } else {
                "DeepSeek • Setup Required"
            }
        }
        HomeUiState(
            greeting = computeGreeting(),
            aiStatusText = statusLabel,
            orbState = if (isSpeaking) VoiceOrbState.SPEAKING else VoiceOrbState.IDLE,
            memoryCount = memCount,
            settings = settings
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(greeting = computeGreeting())
    )

    fun speakQuickTest() {
        val current = uiState.value.settings
        ttsManager.speak(
            text = "ZENITH voice engine is online and ready to assist you.",
            languageTag = current.voiceLanguage.localeTag,
            speechRate = current.ttsSpeechRate
        )
    }

    private fun computeGreeting(): String {
        return when (LocalTime.now().hour) {
            in 5..11 -> "Good Morning"
            in 12..16 -> "Good Afternoon"
            in 17..21 -> "Good Evening"
            else -> "Late Night Focus"
        }
    }
}
