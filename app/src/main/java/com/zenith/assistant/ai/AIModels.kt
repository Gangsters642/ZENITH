package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MemoryItem

/**
 * Future-ready tool declaration placeholder for upcoming Android automation milestones.
 */
data class AIToolSpec(
    val name: String,
    val description: String
)

/**
 * Future-ready structured tool call placeholder.
 */
data class AIToolCall(
    val name: String,
    val argumentsJson: String
)

data class AIRequest(
    val conversation: List<ChatMessage>,
    val settings: AppSettings,
    val memoryContext: List<MemoryItem> = emptyList(),
    val availableTools: List<AIToolSpec> = emptyList()
)

data class AIResponse(
    val text: String,
    val modelUsed: String? = null,
    val finishReason: String? = null,
    val toolCalls: List<AIToolCall> = emptyList()
)
