package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AIProviderType
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings()
    )

    fun setProviderType(type: AIProviderType) = update { it.copy(providerType = type) }
    fun setApiEndpoint(endpoint: String) = update { it.copy(apiEndpoint = endpoint) }
    fun setModelName(model: String) = update { it.copy(modelName = model) }
    fun setApiKey(key: String) = update { it.copy(apiKey = key) }
    fun setVoiceLanguage(language: VoiceLanguage) = update { it.copy(voiceLanguage = language) }
    fun setTtsSpeechRate(rate: Float) = update { it.copy(ttsSpeechRate = rate) }
    fun setThemeStyle(style: ZenithThemeStyle) = update { it.copy(themeStyle = style) }

    fun testTtsVoice() {
        val current = settings.value
        val sample = when (current.voiceLanguage) {
            VoiceLanguage.ENGLISH_US -> "ZENITH voice calibration complete. Ready for your command."
            VoiceLanguage.HINDI_IN -> "नमस्ते, मैं ज़ेनिथ हूँ। आपकी सहायता के लिए तैयार हूँ।"
            VoiceLanguage.URDU_PK -> "السلام علیکم، میں زینتھ ہوں۔ آپ کی مدد کے لیے تیار ہوں۔"
        }
        ttsManager.speak(sample, current.voiceLanguage.localeTag, current.ttsSpeechRate)
    }

    private fun update(block: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settingsRepository.updateSettings(block)
        }
    }
}
