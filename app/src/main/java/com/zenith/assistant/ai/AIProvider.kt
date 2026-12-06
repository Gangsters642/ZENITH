package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings

interface AIProvider {
    suspend fun generateReply(request: AIRequest): Result<AIResponse>
    suspend fun testConnection(settings: AppSettings): Result<String>
}
