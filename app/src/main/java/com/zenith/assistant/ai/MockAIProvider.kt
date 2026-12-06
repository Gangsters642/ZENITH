package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MemoryItem
import com.zenith.assistant.domain.model.MessageSender
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class MockAIProvider(
    private val simulatedDelayMs: Long = 450L
) : AIProvider {

    override suspend fun generateReply(
        conversation: List<ChatMessage>,
        settings: AppSettings,
        memoryContext: List<MemoryItem>
    ): Result<String> {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)

        val latest = conversation.lastOrNull { it.sender == MessageSender.USER }?.content?.trim().orEmpty()
        val lower = latest.lowercase()

        val ownerName = memoryContext
            .firstOrNull { it.category == MemoryCategory.OWNER_PROFILE && it.content.contains("preferred name", ignoreCase = true) }
            ?.content
            ?.substringAfter("is ", "")
            ?.trimEnd('.')
            ?.takeIf { it.isNotBlank() }

        val prefersHinglish = memoryContext.any {
            it.category == MemoryCategory.PREFERENCE && it.content.contains("hinglish", ignoreCase = true)
        }

        val namePrefix = if (ownerName != null) "$ownerName, " else ""

        val reply = when {
            lower.isEmpty() ->
                "I'm here and ready. Ask me anything or tap the microphone to speak."

            lower.contains("what do you remember") || lower.contains("know about me") -> {
                if (memoryContext.isEmpty()) {
                    "My local Memory Vault is currently empty. Tell me your name, preferences, or goals and I will remember them."
                } else {
                    val bullets = memoryContext.joinToString("\n") { "• [${it.category.displayName}] ${it.content}" }
                    "Here is what I retrieved from your local Memory Vault:\n$bullets"
                }
            }

            lower.contains("hello") || lower.contains("hi") || lower.contains("salam") || lower.contains("namaste") -> {
                if (prefersHinglish) {
                    "Hey ${ownerName ?: "boss"}! ZENITH online hai (Mock Mode). Batao aaj kya assist karna hai?"
                } else {
                    "Hello${if (ownerName != null) " $ownerName" else ""}. ZENITH is online in Mock Mode with local memory active. How can I assist you?"
                }
            }

            lower.contains("time") -> {
                val now = LocalTime.now().format(DateTimeFormatter.ofPattern("hh:mm a"))
                if (prefersHinglish) "${namePrefix}abhi local time $now hai."
                else "${namePrefix}the current local time is $now."
            }

            lower.contains("who are you") || lower.contains("zenith") ->
                "I am ZENITH — your personal AI companion with persistent on-device memory. Phase 2 Memory Vault and Conversation History are active."

            prefersHinglish -> {
                val contextHint = memoryContext.firstOrNull {
                    it.category != MemoryCategory.PREFERENCE && it.category != MemoryCategory.OWNER_PROFILE
                }?.let { " (Yaad rakha context: ${it.content})" }.orEmpty()
                "${namePrefix}samajh gaya! Tumne kaha: \"$latest\".$contextHint Mock Mode mein hoon, par tumhari Hinglish preference yaad hai."
            }

            else -> {
                val contextHint = memoryContext.firstOrNull {
                    it.category != MemoryCategory.OWNER_PROFILE
                }?.let { " [Using memory: ${it.content}]" }.orEmpty()
                "${namePrefix}ZENITH (Mock Mode) received: \"$latest\".$contextHint"
            }
        }
        return Result.success(reply)
    }
}
