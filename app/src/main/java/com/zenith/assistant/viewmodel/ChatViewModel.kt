package com.zenith.assistant.viewmodel

import com.zenith.assistant.web.ZenithLiveAgentBus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.Conversation
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.speech.SpeechRecognitionManager
import com.zenith.assistant.speech.SpeechRecognitionState
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val activeConversationId: String? = null,
    val activeProviderLabel: String = "Mock / Offline",
    val inputText: String = "",
    val isLoading: Boolean = false,
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val errorMessage: String? = null,
    val memoryNotice: String? = null,
    val lastAutoSavedMemoryId: String? = null,
    val settings: AppSettings = AppSettings()
)

class ChatViewModel(
    private val chatRepository: ChatRepository,
    private val providerRepository: ProviderRepository,
    private val memoryManager: MemoryManager,
    settingsRepository: SettingsRepository,
    private val speechManager: SpeechRecognitionManager,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    private val inputText = MutableStateFlow("")
    private val isLoading = MutableStateFlow(false)
    private val localError = MutableStateFlow<String?>(null)
    private val memoryNotice = MutableStateFlow<String?>(null)
    private val lastAutoSavedMemoryId = MutableStateFlow<String?>(null)
    private var activeSendJob: Job? = null

    init {
        viewModelScope.launch {
            providerRepository.ensureSeeded()
            chatRepository.ensureActiveConversation()
        }
    }

    val uiState: StateFlow<ChatUiState> = combine(
        chatRepository.messages,
        chatRepository.conversations,
        chatRepository.activeConversationId,
        providerRepository.profilesFlow,
        inputText,
        isLoading,
        speechManager.state,
        ttsManager.isSpeaking,
        settingsRepository.settingsFlow,
        localError,
        memoryNotice,
        lastAutoSavedMemoryId
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val messages = values[0] as List<ChatMessage>
        @Suppress("UNCHECKED_CAST")
        val conversations = values[1] as List<Conversation>
        val activeConvId = values[2] as String?
        @Suppress("UNCHECKED_CAST")
        val profiles = values[3] as List<ProviderProfile>
        val text = values[4] as String
        val loading = values[5] as Boolean
        val speechState = values[6] as SpeechRecognitionState
        val speaking = values[7] as Boolean
        val settings = values[8] as AppSettings
        val error = values[9] as String?
        val notice = values[10] as String?
        val savedId = values[11] as String?

        val enabled = profiles.filter { it.enabled }
        val active = enabled.firstOrNull { it.id == settings.activeProviderId }
            ?: enabled.firstOrNull { it.isDefault }
            ?: enabled.firstOrNull()
        val providerLabel = if (active == null) {
            "No Active Provider"
        } else {
            "${active.displayName} • ${active.modelName.ifBlank { "No Model" }}"
        }

        ChatUiState(
            messages = messages,
            conversations = conversations,
            activeConversationId = activeConvId,
            activeProviderLabel = providerLabel,
            inputText = text,
            isLoading = loading,
            isListening = speechState.isListening,
            isSpeaking = speaking,
            errorMessage = error ?: speechState.errorMessage,
            memoryNotice = notice,
            lastAutoSavedMemoryId = savedId,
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

        activeSendJob = viewModelScope.launch {
            try {
                val result = chatRepository.sendMessage(text, uiState.value.settings)
                result.fold(
                    onSuccess = { outcome ->
                        val notice = listOfNotNull(outcome.fallbackNotice, outcome.memoryNotice).joinToString(" | ")
                        if (notice.isNotBlank()) {
                            memoryNotice.value = notice
                            lastAutoSavedMemoryId.value = outcome.autoSavedMemoryId
                        }
                    },
                    onFailure = { err ->
                        localError.value = err.localizedMessage ?: "Failed to get a response."
                    }
                )
            } catch (_: CancellationException) {
                localError.value = "Request cancelled."
            } finally {
                isLoading.value = false
                activeSendJob = null
            }
        }
    }

    fun cancelGeneration() {
        activeSendJob?.cancel()
        activeSendJob = null
        isLoading.value = false
    }

    fun saveMessageToMemory(content: String) {
        viewModelScope.launch {
            val res = memoryManager.saveMemory(
                content = content,
                category = MemoryCategory.IMPORTANT_FACT,
                importance = 4,
                sourceConversationId = uiState.value.activeConversationId
            )
            memoryNotice.value = res.message
            lastAutoSavedMemoryId.value = res.memory?.id
        }
    }

    fun undoLastAutoSavedMemory() {
        val id = lastAutoSavedMemoryId.value ?: return
        viewModelScope.launch {
            memoryManager.deleteMemory(id)
            memoryNotice.value = "Removed from Memory Vault."
            lastAutoSavedMemoryId.value = null
        }
    }

    fun dismissMemoryNotice() {
        memoryNotice.value = null
        lastAutoSavedMemoryId.value = null
    }

    fun startNewConversation() {
        cancelGeneration()
        viewModelScope.launch {
            ttsManager.stop()
            chatRepository.createNewConversation()
        }
    }

    fun openConversation(conversationId: String) {
        cancelGeneration()
        viewModelScope.launch {
            ttsManager.stop()
            chatRepository.openConversation(conversationId)
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch { chatRepository.deleteConversation(conversationId) }
    }

    fun startVoiceInput() {
        val languageTag = uiState.value.settings.voiceLanguage.localeTag
        speechManager.startListening(languageTag) { spokenText -> inputText.value = spokenText }
    }

    fun stopVoiceInput() = speechManager.stopListening()

    fun speakMessage(text: String) {
        val settings = uiState.value.settings
        ttsManager.speak(text, settings.voiceLanguage.localeTag, settings.ttsSpeechRate)
    }

    fun stopSpeaking() = ttsManager.stop()

    fun clearConversation() {
        cancelGeneration()
        viewModelScope.launch {
            ttsManager.stop()
            chatRepository.clearCurrentConversation()
            localError.value = null
        }
    }

    fun dismissError() {
        localError.value = null
        speechManager.clearError()
    }
}
