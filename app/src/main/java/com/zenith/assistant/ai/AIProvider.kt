package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MemoryItem

interface AIProvider {
    suspend fun generateReply(
        conversation: List<ChatMessage>,
        settings: AppSettings,
        memoryContext: List<MemoryItem> = emptyList()
    ): Result<String>
}
