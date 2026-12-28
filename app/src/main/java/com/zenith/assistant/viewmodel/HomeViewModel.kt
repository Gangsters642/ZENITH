package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ProviderIdentityResolver
import com.zenith.assistant.domain.model.ProviderProtocol
import com.zenith.assistant.domain.model.VoiceOrbState
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalTime

data class HomeUiState(
    val greeting: String = "Welcome back",
    val aiStatusText: String = "Offline • Mock Mode",
    val orbState: VoiceOrbState = VoiceOrbState.IDLE,
    val memoryCount: Int = 0,
    val settings: AppSettings = AppSettings()
)

class HomeViewModel(
    private val settingsRepository: SettingsRepository,
    private val providerRepository: ProviderRepository,
    memoryManager: MemoryManager,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    init {
        viewModelScope.launch { providerRepository.ensureSeeded() }
    }

    val uiState: StateFlow<HomeUiState> = combine(
        settingsRepository.settingsFlow,
        providerRepository.profilesFlow,
        ttsManager.isSpeaking,
        memoryManager.observeMemoryCount()
    ) { settings, profiles, isSpeaking, memCount ->
        val enabled = profiles.filter { it.enabled }
        val active = enabled.firstOrNull { it.id == settings.activeProviderId }
            ?: enabled.firstOrNull { it.isDefault }
            ?: enabled.firstOrNull()

        val statusLabel = ProviderIdentityResolver.formatStatusLabel(active)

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

    fun setFloatingBubbleEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateSettings { it.copy(floatingBubbleEnabled = enabled) }
        }
    }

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
