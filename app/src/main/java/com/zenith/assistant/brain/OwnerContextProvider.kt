package com.zenith.assistant.brain

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MemoryItem
import com.zenith.assistant.memory.MemoryManager

data class OwnerContext(
    val profileLines: List<String> = emptyList(),
    val preferenceLines: List<String> = emptyList(),
    val preferredLanguageInstruction: String = "",
    val responseStyleInstruction: String = ""
) {
    fun formatForPrompt(): String {
        val sections = mutableListOf<String>()
        if (preferredLanguageInstruction.isNotBlank()) {
            sections.add("- Language preference: $preferredLanguageInstruction")
        }
        if (responseStyleInstruction.isNotBlank()) {
            sections.add("- Response style: $responseStyleInstruction")
        }
        profileLines.forEach { sections.add("- Owner profile: $it") }
        preferenceLines.forEach { sections.add("- Saved preference: $it") }
        return sections.joinToString("\n")
    }
}

class OwnerContextProvider(
    private val memoryManager: MemoryManager
) {
    suspend fun buildOwnerContext(settings: AppSettings, includeStoredMemory: Boolean): OwnerContext {
        if (!includeStoredMemory) {
            return OwnerContext(
                preferredLanguageInstruction = settings.preferredLanguage.instruction,
                responseStyleInstruction = settings.responseStyle.instruction
            )
        }

        val profileItems: List<MemoryItem> = memoryManager.getOwnerProfile().take(4)
        val prefItems: List<MemoryItem> = memoryManager.searchMemories("")
            .filter { it.category == MemoryCategory.PREFERENCE }
            .sortedByDescending { it.importance }
            .take(4)

        return OwnerContext(
            profileLines = profileItems.map { it.content },
            preferenceLines = prefItems.map { it.content },
            preferredLanguageInstruction = settings.preferredLanguage.instruction,
            responseStyleInstruction = settings.responseStyle.instruction
        )
    }
}
