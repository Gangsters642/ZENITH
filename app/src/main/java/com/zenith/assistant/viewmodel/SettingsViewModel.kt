package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AIProviderType
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed class ConnectionTestState {
    data object Idle : ConnectionTestState()
    data object Testing : ConnectionTestState()
    data class Success(val message: String) : ConnectionTestState()
    data class Error(val message: String) : ConnectionTestState()
}

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val aiProvider: AIProvider,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings()
    )

    private val _connectionTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val connectionTestState: StateFlow<ConnectionTestState> = _connectionTestState.asStateFlow()

    fun setProviderType(type: AIProviderType) {
        _connectionTestState.value = ConnectionTestState.Idle
        update { it.copy(providerType = type) }
    }

    fun setApiEndpoint(endpoint: String) {
        _connectionTestState.value = ConnectionTestState.Idle
        update { it.copy(apiEndpoint = endpoint) }
    }

    fun setModelName(model: String) {
        _connectionTestState.value = ConnectionTestState.Idle
        update { it.copy(modelName = model) }
    }

    fun saveApiKey(rawKey: String) {
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) return
        _connectionTestState.value = ConnectionTestState.Idle
        update { it.copy(apiKey = cleaned) }
    }

    fun clearApiKey() {
        _connectionTestState.value = ConnectionTestState.Idle
        update { it.copy(apiKey = "") }
    }

    fun setVoiceLanguage(language: VoiceLanguage) = update { it.copy(voiceLanguage = language) }
    fun setTtsSpeechRate(rate: Float) = update { it.copy(ttsSpeechRate = rate) }
    fun setThemeStyle(style: ZenithThemeStyle) = update { it.copy(themeStyle = style) }

    fun testProviderConnection() {
        val current = settings.value
        _connectionTestState.value = ConnectionTestState.Testing
        viewModelScope.launch {
            val result = aiProvider.testConnection(current)
            _connectionTestState.value = result.fold(
                onSuccess = { ConnectionTestState.Success(it) },
                onFailure = { ConnectionTestState.Error(it.localizedMessage ?: "Connection test failed.") }
            )
        }
    }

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
