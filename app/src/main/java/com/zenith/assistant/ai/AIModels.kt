package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.MemoryItem

data class AIToolSpec(
    val name: String,
    val description: String,
    val parametersSchemaJson: String = """{"type":"object","properties":{}}"""
)

data class AIToolCall(
    val name: String,
    val argumentsJson: String,
    val id: String = ""
)

data class AIRequest(
    val conversation: List<ChatMessage>,
    val settings: AppSettings,
    val memoryContext: List<MemoryItem> = emptyList(),
    val preparedSystemPrompt: String? = null,
    val availableTools: List<AIToolSpec> = emptyList(),
    val activeUserTask: String? = null
)

data class AIResponse(
    val text: String,
    val modelUsed: String? = null,
    val providerName: String? = null,
    val finishReason: String? = null,
    val usedFallback: Boolean = false,
    val fallbackReason: String? = null,
    val toolCalls: List<AIToolCall> = emptyList()
)

data class ConnectionTestResult(
    val status: ConnectionStatus,
    val message: String,
    val discoveredModels: List<String> = emptyList()
) {
    val isSuccess: Boolean get() = status == ConnectionStatus.CONNECTED
}
