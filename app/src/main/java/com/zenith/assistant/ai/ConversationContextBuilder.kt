package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MemoryItem
import com.zenith.assistant.domain.model.MessageSender

data class ApiChatMessage(
    val role: String,
    val content: String
)

class ConversationContextBuilder(
    private val maxHistoryMessages: Int = 20,
    private val maxContextChars: Int = 16_000
) {
    fun buildMessages(
        conversation: List<ChatMessage>,
        memoryContext: List<MemoryItem> = emptyList()
    ): List<ApiChatMessage> {
        val systemPrompt = ZenithSystemPrompt.build(memoryContext)
        val validMessages = conversation.filter { msg ->
            !msg.isError && msg.content.isNotBlank() && !isSyntheticWelcome(msg)
        }

        // Take most recent turns while staying within both count and character budgets
        val selectedReversed = mutableListOf<ApiChatMessage>()
        var charBudget = (maxContextChars - systemPrompt.length).coerceAtLeast(1_500)

        for (msg in validMessages.asReversed()) {
            if (selectedReversed.size >= maxHistoryMessages) break
            val content = msg.content.trim()
            if (selectedReversed.isNotEmpty() && content.length > charBudget) {
                break
            }
            val boundedContent = if (content.length > charBudget) {
                content.takeLast(charBudget)
            } else {
                content
            }
            val role = if (msg.sender == MessageSender.USER) "user" else "assistant"
            selectedReversed.add(ApiChatMessage(role = role, content = boundedContent))
            charBudget -= boundedContent.length
        }

        val result = mutableListOf(ApiChatMessage(role = "system", content = systemPrompt))
        result.addAll(selectedReversed.asReversed())
        return result
    }

    private fun isSyntheticWelcome(msg: ChatMessage): Boolean {
        return msg.sender == MessageSender.AI &&
            msg.content.startsWith("Welcome to ZENITH.")
    }
}
