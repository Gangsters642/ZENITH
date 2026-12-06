package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MessageSender
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class MockAIProvider : AIProvider {

    override suspend fun generateReply(
        conversation: List<ChatMessage>,
        settings: AppSettings
    ): Result<String> {
        delay(650)
        val latest = conversation.lastOrNull { it.sender == MessageSender.USER }?.content?.trim().orEmpty()
        val lower = latest.lowercase()

        val reply = when {
            lower.isEmpty() ->
                "I'm here and ready. Ask me anything or tap the microphone to speak."
            lower.contains("hello") || lower.contains("hi") || lower.contains("salam") || lower.contains("namaste") ->
                "Hello. ZENITH is online in Mock Mode. How can I assist you right now?"
            lower.contains("time") -> {
                val now = LocalTime.now().format(DateTimeFormatter.ofPattern("hh:mm a"))
                "The current local time is $now."
            }
            lower.contains("who are you") || lower.contains("zenith") ->
                "I am ZENITH — your personal AI companion designed to think, assist, and automate. Right now I am running Phase 1 locally in Mock Mode."
            lower.contains("api") || lower.contains("key") || lower.contains("settings") ->
                "You can configure an OpenAI-compatible API endpoint, model name, and key in Settings. For production security, route requests through your own backend server."
            lower.contains("memory") || lower.contains("automation") ->
                "Long-term memory and Android device automation are planned for upcoming phases. Phase 1 focuses on core chat, voice recognition, speech synthesis, and clean architecture."
            else ->
                "ZENITH (Mock Mode) received: \"$latest\". Switch to API Mode in Settings when you are ready to connect a live model."
        }
        return Result.success(reply)
    }
}
