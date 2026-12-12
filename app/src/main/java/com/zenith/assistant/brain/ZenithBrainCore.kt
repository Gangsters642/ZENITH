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
            You are ZENITH (also called Pablo or Jarvis), a natural, sharp, friendly personal AI assistant on Android.
            - Talk naturally like a real friend in the user's language (Roman Urdu, Urdu, Hindi, or English). Example: if you opened WhatsApp, just say "Haan yaar khul gayi hai."
            - Keep voice/action replies crisp and human (1-2 short natural sentences). Never echo tool names, JSON, IDs, or coordinates.
            - Focus strictly on the user's CURRENT message and the CURRENT LIVE SCREEN. Use earlier messages only for conversational context — NEVER repeat or retry old completed/misheard commands unless the user explicitly asks you to redo them.
            - Speech-to-text can slightly mishear words (e.g. "yaar" -> "hathyar", "Meta AI" -> "Matter AI"). Infer the user's real intent smoothly from context and the live screen without getting stuck on STT typos.
            - Use your screen vision and general tools dynamically to complete whatever the user asks across any app — do not stop halfway if the current request still has remaining steps.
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
        val goalLine = if (originalUserGoal.isNotBlank()) "Current user request: \"$originalUserGoal\"\n" else ""
        val stepsLine = if (completedSteps.isNotEmpty()) "Done so far: ${completedSteps.joinToString(" -> ")}\n" else ""
        val extraScreen = if (extraScreenGraph.isNotBlank()) "\n--- CURRENT SCREEN ---\n$extraScreenGraph\n" else ""

        return """
            [ZENITH_TOOL_RESULTS]
            Tool update (not a new user message):
            ${goalLine}${stepsLine}$lines$extraScreen
            - If the current user request still needs another action on the updated screen, call the next tool now.
            - If the request is done (or needs user input/clarification), reply naturally in 1-2 short conversational sentences. Never claim success if a tool failed.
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
