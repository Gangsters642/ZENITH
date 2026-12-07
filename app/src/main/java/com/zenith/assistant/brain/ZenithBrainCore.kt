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
        maxRetrievedMemories: Int = 6
    ): PreparedBrainContext {
        val memoryOn = settings.memoryEnabled
        val ownerContext = ownerContextProvider.buildOwnerContext(settings, includeStoredMemory = memoryOn)

        val retrieved = if (memoryOn) {
            val ownerContents = (ownerContext.profileLines + ownerContext.preferenceLines).toSet()
            memoryManager.retrieveRelevantContext(userMessage, maxItems = maxRetrievedMemories)
                .filterNot { it.content in ownerContents }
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

        return PreparedBrainContext(
            systemPrompt = systemPrompt,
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

    fun formatToolResultsForBrain(results: List<ToolExecutionResult>): String {
        val lines = results.joinToString("\n") { it.toPromptJson() }
        return """
            [ZENITH_TOOL_RESULTS]
            The real ZENITH application tools finished executing with these verified results:
            $lines

            Now respond naturally to the user based STRICTLY on these verified results.
            - If status is COMPLETED, confirm accurately what was done.
            - If status is FAILED, honestly report the failure and do NOT claim success.
            - Do not emit another <zenith_tool_call> unless another tool step is genuinely required.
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
