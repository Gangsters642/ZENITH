package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.speech.SpeechRecognitionManager
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val inputText: String = "",
    val isLoading: Boolean = false,
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val errorMessage: String? = null,
    val settings: AppSettings = AppSettings()
)

class ChatViewModel(
    private val chatRepository: ChatRepository,
    settingsRepository: SettingsRepository,
    private val speechManager: SpeechRecognitionManager,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    private val inputText = MutableStateFlow("")
    private val isLoading = MutableStateFlow(false)
    private val localError = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ChatUiState> = combine(
        chatRepository.messages,
        inputText,
        isLoading,
        speechManager.state,
        ttsManager.isSpeaking,
        settingsRepository.settingsFlow,
        localError
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val messages = values[0] as List<ChatMessage>
        val text = values[1] as String
        val loading = values[2] as Boolean
        val speechState = values[3] as com.zenith.assistant.speech.SpeechRecognitionState
        val speaking = values[4] as Boolean
        val settings = values[5] as AppSettings
        val error = values[6] as String?

        ChatUiState(
            messages = messages,
            inputText = text,
            isLoading = loading,
            isListening = speechState.isListening,
            isSpeaking = speaking,
            errorMessage = error ?: speechState.errorMessage,
            settings = settings
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ChatUiState()
    )

    fun onInputChange(newText: String) {
        inputText.value = newText
        if (localError.value != null) localError.value = null
    }

    fun sendMessage() {
        val text = inputText.value.trim()
        if (text.isEmpty() || isLoading.value) return

        inputText.value = ""
        localError.value = null
        isLoading.value = true

        viewModelScope.launch {
            val result = chatRepository.sendMessage(text, uiState.value.settings)
            isLoading.value = false
            result.onFailure { err ->
                localError.value = err.localizedMessage ?: "Failed to get a response."
            }
        }
    }

    fun startVoiceInput() {
        val languageTag = uiState.value.settings.voiceLanguage.localeTag
        speechManager.startListening(languageTag) { spokenText ->
            inputText.value = spokenText
        }
    }

    fun stopVoiceInput() {
        speechManager.stopListening()
    }

    fun speakMessage(text: String) {
        val settings = uiState.value.settings
        ttsManager.speak(text, settings.voiceLanguage.localeTag, settings.ttsSpeechRate)
    }

    fun stopSpeaking() {
        ttsManager.stop()
    }

    fun clearConversation() {
        ttsManager.stop()
        chatRepository.clearConversation()
        localError.value = null
    }

    fun dismissError() {
        localError.value = null
        speechManager.clearError()
    }
}
