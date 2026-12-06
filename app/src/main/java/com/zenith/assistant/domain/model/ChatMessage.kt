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
    val content: String,
    val sender: MessageSender,
    val timestamp: String = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")),
    val isError: Boolean = false
)
