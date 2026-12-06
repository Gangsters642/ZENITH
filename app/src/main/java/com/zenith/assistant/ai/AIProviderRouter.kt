package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AIProviderType
import com.zenith.assistant.domain.model.AppSettings

class AIProviderRouter(
    private val mockProvider: AIProvider,
    private val deepSeekProvider: AIProvider
) : AIProvider {

    override suspend fun generateReply(request: AIRequest): Result<AIResponse> {
        return when (request.settings.providerType) {
            AIProviderType.MOCK -> mockProvider.generateReply(request)
            AIProviderType.DEEPSEEK -> deepSeekProvider.generateReply(request)
        }
    }

    override suspend fun testConnection(settings: AppSettings): Result<String> {
        return when (settings.providerType) {
            AIProviderType.MOCK -> mockProvider.testConnection(settings)
            AIProviderType.DEEPSEEK -> deepSeekProvider.testConnection(settings)
        }
    }
}
