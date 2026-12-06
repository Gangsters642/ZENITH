package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage

interface AIProvider {
    suspend fun generateReply(
        conversation: List<ChatMessage>,
        settings: AppSettings
    ): Result<String>
}
