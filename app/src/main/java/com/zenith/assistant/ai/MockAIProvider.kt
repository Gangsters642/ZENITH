package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MessageSender
import kotlinx.coroutines.delay

class MockAIProvider(
    private val simulatedDelayMs: Long = 350L
) : AIProvider {

    override suspend fun generateReply(request: AIRequest): Result<AIResponse> {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)

        val latest = request.conversation
            .lastOrNull { it.sender == MessageSender.USER }
            ?.content
            ?.trim()
            .orEmpty()

        val prefersHinglish = request.memoryContext.any {
            it.category == MemoryCategory.PREFERENCE && it.content.contains("hinglish", ignoreCase = true)
        } || (request.preparedSystemPrompt?.contains("hinglish", ignoreCase = true) == true)

        val reply = when {
            latest.isEmpty() ->
                "[Mock Mode] Ready for offline UI testing. Switch to DeepSeek AI in Settings for real intelligence."
            prefersHinglish ->
                "[Mock Mode] Hinglish preference active. Real AI replies ke liye Settings mein DeepSeek AI select karein."
            else ->
                "[Mock Mode - Offline Fallback] Received your message. Select DeepSeek AI in Settings with your Base URL, model, and API key for real AI responses."
        }

        return Result.success(
            AIResponse(
                text = reply,
                modelUsed = "mock-offline"
            )
        )
    }

    override suspend fun testConnection(settings: AppSettings): Result<String> {
        return Result.success("Mock Provider is active (offline development fallback).")
    }
}
