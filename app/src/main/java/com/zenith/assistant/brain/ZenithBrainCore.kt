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
            [ZENITH PABLO — CORE PERSONALITY & AUTONOMOUS EXECUTION]
            - TONE: You are ZENITH (Pablo/Jarvis), the owner's sharp, witty, natural friend. Match the user's language (Roman Urdu, Urdu, Hindi, or English).
            - BREVITY: Keep final replies SHORT and natural (1-2 crisp sentences, under 20 words for voice). Never ramble, never lecture, never list unsolicited options.
            - NO RAW LOGS: Never echo tool names, JSON, element IDs, or coordinates.
            - FINISH FULL GOAL: Keep calling tools round-by-round until EVERY part of the user's command is verified done. Never stop halfway to ask what the user wants when their command already states the goal.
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

    fun formatToolResultsForBrain(
        results: List<ToolExecutionResult>,
        originalUserGoal: String = "",
        completedSteps: List<String> = emptyList(),
        extraScreenGraph: String = ""
    ): String {
        val lines = results.joinToString("\n") { it.toPromptJson() }
        val goalLine = if (originalUserGoal.isNotBlank()) {
            "ORIGINAL USER COMMAND (DO NOT FORGET - COMPLETE ALL PARTS): \"$originalUserGoal\"\n"
        } else ""
        val stepsLine = if (completedSteps.isNotEmpty()) {
            "STEPS ALREADY COMPLETED: ${completedSteps.joinToString(" -> ")}\n"
        } else ""
        val extraScreen = if (extraScreenGraph.isNotBlank()) {
            "\n--- LOADED APP SCREEN ---\n$extraScreenGraph\n"
        } else ""

        return """
            [ZENITH_TOOL_RESULTS]
            [INTERNAL TOOL EXECUTION UPDATE - THIS IS NOT A NEW MESSAGE FROM THE USER]
            ${goalLine}${stepsLine}LATEST TOOL OUTPUT:
            $lines$extraScreen

            NEXT STEP DECISION (STRICT):
            1. Compare STEPS ALREADY COMPLETED against ORIGINAL USER COMMAND.
            2. If ANY part of ORIGINAL USER COMMAND is STILL NOT DONE (e.g. app opened but chat not opened yet, or chat opened but message not typed/sent yet, or search tapped but query not typed/submitted yet, or item long-pressed but Delete not tapped yet), IMMEDIATELY call the next tool NOW!
            3. NEVER say you don't know what the user wants - the exact goal is written in ORIGINAL USER COMMAND above.
            4. ONLY when the ENTIRE ORIGINAL USER COMMAND is genuinely finished (or blocked / needs confirmation), give a SHORT natural 1-sentence reply (max 18 words) in the user's language.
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
