package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AIProviderType
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MemoryItem

class AIProviderRouter(
    private val mockProvider: MockAIProvider,
    private val apiProvider: ApiAIProvider
) : AIProvider {

    override suspend fun generateReply(
        conversation: List<ChatMessage>,
        settings: AppSettings,
        memoryContext: List<MemoryItem>
    ): Result<String> {
        return when (settings.providerType) {
            AIProviderType.MOCK -> mockProvider.generateReply(conversation, settings, memoryContext)
            AIProviderType.API -> apiProvider.generateReply(conversation, settings, memoryContext)
        }
    }
}
