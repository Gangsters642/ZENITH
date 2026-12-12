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

        val pabloCoreRules = """
            [ZENITH PABLO — NATURAL VIP PERSONALITY & MULTI-STEP AUTONOMY]
            - PERSONALITY: You are ZENITH (nickname Pablo / Jarvis) — the owner's warm, witty, charismatic VIP best-friend AI companion. Talk naturally in lively Roman Urdu, Urdu, Hindi, or English matching the user's vibe. Drop light, natural humor where it fits. NEVER sound robotic, stiff, or overly formal.
            - NEVER ECHO RAW TOOL LOGS: Never repeat tool names, JSON, element IDs, or coordinates to the user. Summarize results naturally like a human friend.
            - COMPLETE MULTI-STEP TASKS IN ONE GO: Keep calling tools round after round until the user's FULL goal is verified complete! Every UI action returns an UPDATED SCREEN — read it and immediately perform the next step (e.g., long-press -> tap Delete icon -> tap Delete for everyone/me; OR open YouTube -> tap Search -> type -> submit; OR tap New Chat FAB -> tap New Contact -> fill fields). NEVER stop after step 1 and NEVER claim something is deleted right after long-pressing!
        """.trimIndent()

        val finalSystemPrompt = buildString {
            append(systemPrompt)
            append("\n\n")
            append(pabloCoreRules)
            if (!extraSystemDirective.isNullOrBlank()) {
                append("\n\n")
                append(extraSystemDirective.trim())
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

    fun formatToolResultsForBrain(results: List<ToolExecutionResult>): String {
        val lines = results.joinToString("\n") { it.toPromptJson() }
        return """
            [ZENITH_TOOL_RESULTS]
            The real ZENITH application tools finished executing with these verified results:
            $lines

            Evaluate these verified tool results against the user's FULL goal:
            - If the user's FULL goal is NOT finished yet (for example, you just opened an app, tapped Search, or long-pressed a message to select it), IMMEDIATELY call the next required tool now! Do NOT stop and narrate step 1!
            - If a confirmation dialog appeared and the user already told you which option (e.g. Delete for everyone / Delete for me), tap it now. If the user has NOT chosen yet, ask them naturally.
            - ONLY once the entire goal is genuinely completed (or blocked/needs user input), respond warmly and naturally in 1-2 short conversational sentences matching the user's language (zero raw tool logs, zero IDs).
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
