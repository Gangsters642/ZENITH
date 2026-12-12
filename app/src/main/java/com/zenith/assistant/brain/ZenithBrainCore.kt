package com.zenith.assistant.brain

import com.zenith.assistant.ai.ZenithSystemPrompt
import com.zenith.assistant.brain.tools.BrainToolCallParser
import com.zenith.assistant.brain.tools.ParsedToolCall
import com.zenith.assistant.brain.tools.ToolExecutionContext
import com.zenith.assistant.brain.tools.ToolExecutionResult
import com.zenith.assistant.brain.tools.ToolExecutionStatus
import com.zenith.assistant.brain.tools.ZenithToolRegistry
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.MemoryItem
import com.zenith.assistant.memory.MemoryExtractor
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.memory.SaveOutcome

data class PreparedBrainContext(
    val systemPrompt: String,
    val retrievedMemories: List<MemoryItem>,
    val ownerContext: OwnerContext
)

data class ProcessedBrainReply(
    val visibleText: String,
    val memoryNotice: String? = null,
    val lastSavedMemoryId: String? = null
)

class ZenithBrainCore(
    private val memoryManager: MemoryManager,
    private val memoryExtractor: MemoryExtractor = MemoryExtractor(),
    private val ownerContextProvider: OwnerContextProvider = OwnerContextProvider(memoryManager),
    val toolRegistry: ZenithToolRegistry = ZenithToolRegistry()
) {
    suspend fun prepareContext(
        userMessage: String,
        settings: AppSettings,
        maxRetrievedMemories: Int = 6,
        extraSystemDirective: String? = null
    ): PreparedBrainContext {
        val memoryOn = settings.memoryEnabled
        val ownerContext = ownerContextProvider.buildOwnerContext(settings, includeStoredMemory = memoryOn)

        val retrieved = if (memoryOn) {
            val ownerContents = (ownerContext.profileLines + ownerContext.preferenceLines).toSet()
            val queryMemories = memoryManager.retrieveRelevantContext(userMessage, maxItems = maxRetrievedMemories.coerceAtLeast(8))
            val anchorMemories = memoryManager.retrieveRelevantContext(
                "creator owner name preference personal project favorite habit friend goal",
                maxItems = 6
            )
            (queryMemories + anchorMemories)
                .distinctBy { it.id }
                .filterNot { it.content in ownerContents }
                .take(12)
        } else {
            emptyList()
        }

        val manifest = toolRegistry.buildCapabilityManifest().takeIf { toolRegistry.getAllTools().isNotEmpty() }

        val systemPrompt = ZenithSystemPrompt.build(
            memoryContext = retrieved,
            customOverride = settings.customSystemPrompt,
            ownerContext = ownerContext,
            enableAiMemoryExtraction = memoryOn,
            toolManifest = manifest
        )

        val isVoice = extraSystemDirective?.contains("VOICE_COMPANION_MODE") == true
        val masterHeader = MasterMindBrain.buildMasterSystemHeader(
            ownerContext = ownerContext,
            coreMemories = retrieved,
            isVoiceMode = isVoice
        )

        val finalSystemPrompt = buildString {
            append(masterHeader)
            append("\n\n=== TECHNICAL CAPABILITIES & TOOL PROTOCOLS ===\n")
            append(systemPrompt)
            if (!extraSystemDirective.isNullOrBlank()) {
                append("\n\n=== LIVE SESSION CONTEXT ===\n")
                append(extraSystemDirective.replace("VOICE_COMPANION_MODE", "").trim())
            }
        }

        return PreparedBrainContext(
            systemPrompt = finalSystemPrompt,
            retrievedMemories = retrieved,
            ownerContext = ownerContext
        )
    }

    fun extractToolCalls(rawModelText: String): List<ParsedToolCall> {
        return BrainToolCallParser.parse(rawModelText).toolCalls
    }

    suspend fun executeToolCalls(
        calls: List<ParsedToolCall>,
        conversationId: String
    ): List<ToolExecutionResult> {
        val ctx = ToolExecutionContext(activeConversationId = conversationId)
        return calls.map { call ->
            toolRegistry.execute(call.toolName, call.args, ctx)
        }
    }

    fun formatToolResultsForBrain(
        results: List<ToolExecutionResult>,
        originalUserGoal: String = "",
        completedSteps: List<String> = emptyList(),
        extraScreenGraph: String = ""
    ): String {
        val lines = results.joinToString("\n") { it.toPromptJson() }
        val goalLine = if (originalUserGoal.isNotBlank()) "Current user request: \"$originalUserGoal\"\n" else ""
        val stepsLine = if (completedSteps.isNotEmpty()) "Done so far: ${completedSteps.joinToString(" -> ")}\n" else ""
        val extraScreen = if (extraScreenGraph.isNotBlank()) "\n--- UPDATED SCREEN ---\n$extraScreenGraph\n" else ""

        return """
            [ZENITH_TOOL_RESULTS]
            Tool update (not a new user message):
            ${goalLine}${stepsLine}$lines$extraScreen
            - Check strictly: Is EVERY part of Current user request already completed?
              * If YES -> STOP calling tools immediately and reply in 2-6 natural words! NEVER do any extra action that the user did not ask for!
              * If NO (an explicitly requested part is still remaining) -> call the next required tool now.
              * If a tool FAILED -> try one clean recovery or report the exact issue briefly and honestly.
        """.trimIndent()
    }

    fun buildFallbackVerifiedSummary(results: List<ToolExecutionResult>): String {
        return results.joinToString("\n") { res ->
            val prefix = if (res.status == ToolExecutionStatus.COMPLETED) "Completed" else "Failed"
            "[$prefix: ${res.toolName}] ${res.summary}"
        }
    }

    suspend fun processModelReply(
        rawModelText: String,
        userMessage: String,
        conversationId: String,
        settings: AppSettings
    ): ProcessedBrainReply {
        val withoutToolTags = BrainToolCallParser.parse(rawModelText).visibleTextWithoutTags
        val parsed = BrainMemoryActionParser.parse(withoutToolTags)
        if (!settings.memoryEnabled) {
            return ProcessedBrainReply(visibleText = parsed.visibleText)
        }

        if (memoryExtractor.isSensitive(userMessage)) {
            return ProcessedBrainReply(
                visibleText = parsed.visibleText,
                memoryNotice = "Sensitive credentials or payment details are never saved to ZENITH Memory."
            )
        }

        val notices = mutableListOf<String>()
        var lastSavedId: String? = null

        for (action in parsed.actions) {
            when (action) {
                is BrainMemoryAction.Save -> {
                    val res = memoryManager.saveMemory(
                        content = action.content,
                        category = action.category,
                        importance = action.importance,
                        sourceConversationId = conversationId,
                        tags = action.tags
                    )
                    when (res.outcome) {
                        SaveOutcome.CREATED, SaveOutcome.UPDATED_EXISTING -> {
                            lastSavedId = res.memory?.id
                            notices.add("Saved (${action.category.displayName}): ${action.content}")
                        }
                        SaveOutcome.REJECTED_SENSITIVE -> notices.add(res.message)
                        SaveOutcome.REJECTED_EMPTY -> Unit
                    }
                }
                is BrainMemoryAction.Forget -> {
                    val removed = memoryManager.forgetMatching(action.query)
                    if (removed > 0) {
                        notices.add("Forgot $removed memory item(s) matching \"${action.query}\".")
                    }
                }
            }
        }

        return ProcessedBrainReply(
            visibleText = parsed.visibleText,
            memoryNotice = notices.joinToString(" • ").takeIf { it.isNotBlank() },
            lastSavedMemoryId = lastSavedId
        )
    }
}
