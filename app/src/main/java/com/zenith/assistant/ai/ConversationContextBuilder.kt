package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MemoryItem
import com.zenith.assistant.domain.model.MessageSender

data class ApiChatMessage(
    val role: String,
    val content: String
)

class ConversationContextBuilder(
    private val defaultMaxHistoryMessages: Int = 16,
    private val maxContextChars: Int = 16_000
) {
    fun buildMessages(request: AIRequest): List<ApiChatMessage> {
        val systemPrompt = request.preparedSystemPrompt
            ?.takeIf { it.isNotBlank() }
            ?: ZenithSystemPrompt.build(
                memoryContext = request.memoryContext,
                customOverride = request.settings.customSystemPrompt
            )
        val limit = request.settings.contextMessageLimit.coerceIn(4, 30)
        return buildInternal(
            conversation = request.conversation,
            systemPrompt = systemPrompt,
            maxHistoryMessages = limit,
            excludeMockMessages = true
        )
    }

    fun buildMessages(
        conversation: List<ChatMessage>,
        memoryContext: List<MemoryItem> = emptyList()
    ): List<ApiChatMessage> {
        val systemPrompt = ZenithSystemPrompt.build(memoryContext)
        return buildInternal(
            conversation = conversation,
            systemPrompt = systemPrompt,
            maxHistoryMessages = defaultMaxHistoryMessages,
            excludeMockMessages = true
        )
    }

    private fun buildInternal(
        conversation: List<ChatMessage>,
        systemPrompt: String,
        maxHistoryMessages: Int,
        excludeMockMessages: Boolean
    ): List<ApiChatMessage> {
        val validMessages = conversation.filter { msg ->
            !msg.isError &&
                msg.content.isNotBlank() &&
                !isSyntheticWelcome(msg) &&
                (!excludeMockMessages || !isOldMockOutput(msg))
        }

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

    private fun isOldMockOutput(msg: ChatMessage): Boolean {
        return msg.sender == MessageSender.AI &&
            (msg.content.startsWith("[Mock Mode") || msg.content.contains("same canned mode", ignoreCase = true))
    }
}
