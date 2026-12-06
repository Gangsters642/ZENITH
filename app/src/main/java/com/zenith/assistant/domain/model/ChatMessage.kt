package com.zenith.assistant.domain.model

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID

enum class MessageSender {
    USER,
    AI
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val conversationId: String = "",
    val content: String,
    val sender: MessageSender,
    val timestamp: String = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")),
    val createdAt: Long = System.currentTimeMillis(),
    val isError: Boolean = false
)
