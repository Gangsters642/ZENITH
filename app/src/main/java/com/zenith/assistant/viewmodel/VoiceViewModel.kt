package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.VoiceOrbState
import com.zenith.assistant.speech.SpeechRecognitionManager
import com.zenith.assistant.speech.SpeechRecognitionState
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class VoiceUiState(
    val orbState: VoiceOrbState = VoiceOrbState.IDLE,
    val recognizedText: String = "",
    val aiResponseText: String = "Tap the orb and speak to ZENITH.",
    val isSpeechAvailable: Boolean = true,
    val isProcessing: Boolean = false,
    val isSpeaking: Boolean = false,
    val errorMessage: String? = null,
    val settings: AppSettings = AppSettings()
)

class VoiceViewModel(
    private val chatRepository: ChatRepository,
    settingsRepository: SettingsRepository,
    private val speechManager: SpeechRecognitionManager,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    private val isProcessing = MutableStateFlow(false)
    private val latestAiResponse = MutableStateFlow("Tap the orb and speak to ZENITH.")
    private val localError = MutableStateFlow<String?>(null)

    val uiState: StateFlow<VoiceUiState> = combine(
        speechManager.state,
        ttsManager.isSpeaking,
        isProcessing,
        latestAiResponse,
        settingsRepository.settingsFlow,
        localError
    ) { values ->
        val speechState = values[0] as SpeechRecognitionState
        val isSpeaking = values[1] as Boolean
        val processing = values[2] as Boolean
        val response = values[3] as String
        val settings = values[4] as AppSettings
        val error = values[5] as String?

        val orbState = when {
            speechState.isListening -> VoiceOrbState.LISTENING
            processing -> VoiceOrbState.PROCESSING
            isSpeaking -> VoiceOrbState.SPEAKING
            else -> VoiceOrbState.IDLE
        }

        val liveTranscript = speechState.partialText.ifBlank { speechState.finalText }

        VoiceUiState(
            orbState = orbState,
            recognizedText = liveTranscript,
            aiResponseText = response,
            isSpeechAvailable = speechState.isAvailable,
            isProcessing = processing,
            isSpeaking = isSpeaking,
            errorMessage = error ?: speechState.errorMessage,
            settings = settings
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = VoiceUiState(isSpeechAvailable = speechManager.checkAvailability())
    )

    fun startListening() {
        ttsManager.stop()
        localError.value = null
        speechManager.clearError()

        val settings = uiState.value.settings
        speechManager.startListening(settings.voiceLanguage.localeTag) { spokenText ->
            processSpokenPrompt(spokenText)
        }
    }

    fun stopListening() {
        speechManager.stopListening()
    }

    fun stopSpeaking() {
        ttsManager.stop()
    }

    fun replayLastResponse() {
        val settings = uiState.value.settings
        ttsManager.speak(
            text = latestAiResponse.value,
            languageTag = settings.voiceLanguage.localeTag,
            speechRate = settings.ttsSpeechRate
        )
    }

    fun reportPermissionDenied() {
        localError.value = "Microphone permission was denied. Enable it in Android Settings to use voice mode."
    }

    private fun processSpokenPrompt(spokenText: String) {
        if (spokenText.isBlank()) return
        isProcessing.value = true
        localError.value = null

        viewModelScope.launch {
            val settings = uiState.value.settings
            val result = chatRepository.sendMessage(spokenText, settings)
            isProcessing.value = false

            result.fold(
                onSuccess = { outcome ->
                    latestAiResponse.value = outcome.aiMessage.content
                    ttsManager.speak(
                        text = outcome.aiMessage.content,
                        languageTag = settings.voiceLanguage.localeTag,
                        speechRate = settings.ttsSpeechRate
                    )
                },
                onFailure = { error ->
                    localError.value = error.localizedMessage ?: "Unable to process voice request."
                }
            )
        }
    }
}
