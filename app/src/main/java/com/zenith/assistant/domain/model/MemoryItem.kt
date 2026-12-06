package com.zenith.assistant.domain.model

import java.util.UUID

enum class MemoryCategory(val displayName: String) {
    OWNER_PROFILE("Owner Profile"),
    PREFERENCE("Personal Preferences"),
    IMPORTANT_FACT("Important Facts"),
    PROJECTS_GOALS("Projects & Goals"),
    CONVERSATION_SUMMARY("Conversation Summaries"),
    REMINDER_CONTEXT("Reminders & Context")
}

data class MemoryItem(
    val id: String = UUID.randomUUID().toString(),
    val content: String,
    val category: MemoryCategory,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val importance: Int = 3,
    val sourceConversationId: String? = null,
    val tags: List<String> = emptyList()
)
