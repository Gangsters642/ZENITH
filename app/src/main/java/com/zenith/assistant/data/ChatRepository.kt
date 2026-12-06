package com.zenith.assistant.data

import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MessageSender
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class ChatRepository(
    private val aiProvider: AIProvider
) {
    private val _messages = MutableStateFlow(
        listOf(
            ChatMessage(
                content = "Welcome to ZENITH. I am online and ready to assist. Type a message or tap the microphone to talk.",
                sender = MessageSender.AI
            )
        )
    )
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    suspend fun sendMessage(text: String, settings: AppSettings): Result<ChatMessage> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Message cannot be empty."))
        }

        val userMessage = ChatMessage(content = cleaned, sender = MessageSender.USER)
        _messages.update { it + userMessage }

        val result = aiProvider.generateReply(_messages.value, settings)
        return result.fold(
            onSuccess = { replyText ->
                val aiMessage = ChatMessage(content = replyText, sender = MessageSender.AI)
                _messages.update { it + aiMessage }
                Result.success(aiMessage)
            },
            onFailure = { error ->
                val errorText = error.localizedMessage ?: "Unable to reach AI provider."
                val errorMsg = ChatMessage(
                    content = errorText,
                    sender = MessageSender.AI,
                    isError = true
                )
                _messages.update { it + errorMsg }
                Result.failure(error)
            }
        )
    }

    fun clearConversation() {
        _messages.value = listOf(
            ChatMessage(
                content = "Conversation cleared. Ready for a fresh start.",
                sender = MessageSender.AI
            )
        )
    }
}
