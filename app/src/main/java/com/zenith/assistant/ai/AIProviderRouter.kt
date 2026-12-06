package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AIProviderType
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage

class AIProviderRouter(
    private val mockProvider: MockAIProvider,
    private val apiProvider: ApiAIProvider
) : AIProvider {

    override suspend fun generateReply(
        conversation: List<ChatMessage>,
        settings: AppSettings
    ): Result<String> {
        return when (settings.providerType) {
            AIProviderType.MOCK -> mockProvider.generateReply(conversation, settings)
            AIProviderType.API -> apiProvider.generateReply(conversation, settings)
        }
    }
}
