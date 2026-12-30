package com.zenith.assistant.data

import com.zenith.assistant.web.ZenithLiveAgentBus

import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.agent.AgentExecutionContext
import com.zenith.assistant.agent.withScopedTools
import com.zenith.assistant.brain.BrainOutputSanitizer
import com.zenith.assistant.brain.MasterMindBrain
import com.zenith.assistant.brain.ZenithBrainCore
import com.zenith.assistant.brain.tools.ParsedToolCall
import com.zenith.assistant.brain.tools.ToolExecutionResult
import com.zenith.assistant.brain.tools.ToolExecutionStatus
import org.json.JSONObject
import com.zenith.assistant.data.local.ConversationDao
import com.zenith.assistant.data.local.ConversationEntity
import com.zenith.assistant.data.local.MessageEntity
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.Conversation
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.memory.ExtractionResult
import com.zenith.assistant.memory.MemoryExtractor
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.memory.SaveOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SendMessageOutcome(
    val aiMessage: ChatMessage,
    val memoryNotice: String? = null,
    val autoSavedMemoryId: String? = null,
    val fallbackNotice: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatRepository(
    private val aiProvider: AIProvider,
    private val conversationDao: ConversationDao,
    private val memoryManager: MemoryManager,
    private val memoryExtractor: MemoryExtractor = MemoryExtractor(),
    private val injectMemoryIntoPrompt: Boolean = true,
    private val brainCore: ZenithBrainCore = ZenithBrainCore(memoryManager, memoryExtractor)
) {
    private val initMutex = Mutex()
    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    val conversations: Flow<List<Conversation>> = conversationDao.observeConversations()
        .map { list -> list.map { it.toDomain() } }
        .catch { emit(emptyList()) }

    val messages: Flow<List<ChatMessage>> = _activeConversationId
        .flatMapLatest { convId ->
            if (convId == null) flowOf(emptyList())
            else conversationDao.observeMessages(convId).map { list -> list.map { it.toDomain() } }
        }
        .catch { emit(emptyList()) }

    suspend fun ensureActiveConversation(): String = initMutex.withLock {
        val currentId = _activeConversationId.value
        if (currentId != null && conversationDao.getConversationById(currentId) != null) {
            return currentId
        }
        val existing = conversationDao.getAllConversations().firstOrNull()
        if (existing != null) {
            _activeConversationId.value = existing.id
            return existing.id
        }
        return createConversationInternal()
    }

    suspend fun createNewConversation(): String = initMutex.withLock {
        createConversationInternal()
    }

    suspend fun openConversation(conversationId: String) {
        if (conversationDao.getConversationById(conversationId) != null) {
            _activeConversationId.value = conversationId
        }
    }

    suspend fun deleteConversation(conversationId: String) = initMutex.withLock {
        conversationDao.deleteConversation(conversationId)
        if (_activeConversationId.value == conversationId) {
            val next = conversationDao.getAllConversations().firstOrNull()
            _activeConversationId.value = next?.id ?: createConversationInternal()
        }
    }

    suspend fun sendMessage(text: String, settings: AppSettings, systemDirectiveOverride: String? = null): Result<SendMessageOutcome> {
        val searchModeOn = ZenithLiveAgentBus.searchModeEnabled.value
        val deepThinkOn = ZenithLiveAgentBus.deepThinkEnabled.value
        if (searchModeOn || deepThinkOn) {
            val lbl = when {
                searchModeOn && deepThinkOn -> "Deep Web Research"
                searchModeOn -> "Live Web Search"
                else -> "Deep Thinking"
            }
            ZenithLiveAgentBus.startProgress(lbl, if (searchModeOn) "Searching live web..." else "Deep thinking in progress...")
        }
        val combinedSystemDirective = buildString {
            if (!systemDirectiveOverride.isNullOrBlank()) {
                append(systemDirectiveOverride.trim())
                append("\n")
            }
            if (searchModeOn) {
                append("LIVE WEB SEARCH MODE ON: You MUST call web_search (and read_webpage if needed) to grab live data across websites, then provide a clean summary citing source domains.\n")
            }
            if (deepThinkOn) {
                append("DEEP THINKING MODE ON: Reason deeply step-by-step, verify edge cases, and deliver a sharp, thorough answer.\n")
            }
        }.trim().takeIf { it.isNotEmpty() }

        val cleaned = text.trim()
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Message cannot be empty."))
        }

        val convId = ensureActiveConversation()
        val now = System.currentTimeMillis()

        val existingMessages = conversationDao.getMessages(convId).map { it.toDomain() }
        val isFirstUserMessage = existingMessages.none { it.sender == MessageSender.USER }

        val userMessage = ChatMessage(
            conversationId = convId,
            content = cleaned,
            sender = MessageSender.USER,
            createdAt = now
        )
        conversationDao.insertMessage(MessageEntity.fromDomain(userMessage))

        if (isFirstUserMessage) {
            val autoTitle = cleaned.take(42).let { if (cleaned.length > 42) "$it..." else it }
            conversationDao.updateConversationTitle(convId, autoTitle, now)
        } else {
            conversationDao.touchConversation(convId, now)
        }

        val effectiveSettings = if (injectMemoryIntoPrompt) settings else settings.copy(memoryEnabled = false)
        val useUniversalScope = brainCore.toolRegistry.getTool("android_agent") != null &&
            AgentExecutionContext.currentAllowedTools() == null
        return if (useUniversalScope) {
            withScopedTools(MasterMindBrain.UNIVERSAL_ACTIVE_TOOLSET, source = "universal_brain") {
                executeBrainTurn(convId, cleaned, now, effectiveSettings, combinedSystemDirective)
            }
        } else {
            executeBrainTurn(convId, cleaned, now, effectiveSettings, combinedSystemDirective)
        }
    }

    private suspend fun executeBrainTurn(
        convId: String,
        cleaned: String,
        now: Long,
        effectiveSettings: AppSettings,
        combinedSystemDirective: String?
    ): Result<SendMessageOutcome> {
        val preparedBrain = brainCore.prepareContext(cleaned, effectiveSettings, extraSystemDirective = combinedSystemDirective)
        val rawHistory = conversationDao.getMessages(convId).map { it.toDomain() }
        val isVoiceSession = combinedSystemDirective?.contains("VOICE_COMPANION_MODE") == true
        val lowerCmd = cleaned.lowercase()
        val isFreshGreeting = lowerCmd in setOf("hi", "hello", "hey", "salam", "assalam o alaikum", "aoa", "kaise ho", "kya haal hai", "new chat", "new topic") ||
            lowerCmd.startsWith("hi ") || lowerCmd.startsWith("hello ") || lowerCmd.startsWith("salam ")
        val isFreshActionCmd = lowerCmd.contains("whatsapp") || lowerCmd.contains("youtube") ||
            lowerCmd.contains("delete") || lowerCmd.contains("clear chat") || lowerCmd.contains("block") ||
            lowerCmd.contains("contact") || lowerCmd.contains("3-dot") || lowerCmd.contains("three dot") ||
            lowerCmd.contains("kholo") || lowerCmd.contains("open ") || lowerCmd.contains("setting")
        val slicedHistory = if (isVoiceSession) {
            when {
                isFreshGreeting -> rawHistory.takeLast(1)
                isFreshActionCmd -> {
                    val cutoffMs = now - (90 * 1000L) // Tight 90s / max 3-msg window so old weather/topics NEVER bleed in!
                    val recent = rawHistory.filter { it.createdAt >= cutoffMs }.takeLast(3)
                    if (recent.isEmpty()) rawHistory.takeLast(1) else recent
                }
                else -> {
                    val cutoffMs = now - (3 * 60 * 1000L)
                    val recent = rawHistory.filter { it.createdAt >= cutoffMs }.takeLast(4)
                    if (recent.isEmpty()) rawHistory.takeLast(1) else recent
                }
            }
        } else {
            rawHistory.takeLast(22)
        }
        val workingConversation = slicedHistory.map { msg ->
            if (msg.sender == MessageSender.USER && (msg.content.startsWith("[ZENITH") || msg.content.startsWith("[LIVE WEB"))) {
                val stripped = msg.content.substringAfter("] ", msg.content).trim()
                msg.copy(content = stripped.ifEmpty { msg.content })
            } else msg
        }.toMutableList()

        val registeredToolSpecs = brainCore.toolRegistry.toAIToolSpecs()
        val firstRequest = AIRequest(
            conversation = workingConversation,
            settings = effectiveSettings,
            memoryContext = preparedBrain.retrievedMemories,
            preparedSystemPrompt = preparedBrain.systemPrompt,
            availableTools = registeredToolSpecs,
            activeUserTask = cleaned
        )

        val firstResult = try {
            aiProvider.generateReply(firstRequest)
        } catch (ce: CancellationException) {
            throw ce
        }

        val initialResponse = firstResult.getOrElse { error ->
            return persistAndFail(convId, error)
        }

        var currentResponse = initialResponse
        var finalRawText = initialResponse.text
        val isMock = initialResponse.modelUsed == "mock-offline"
        val fallbackNotice = initialResponse.fallbackReason
        val toolNotices = mutableListOf<String>()

        // Real Brain Tool Execution Loop: supports BOTH native OpenAI tool_calls AND XML <zenith_tool_call>
        var round = 0
        val completedStepsLog = mutableListOf<String>()
        val callSigCounts = mutableMapOf<String, Int>()
        var consecutiveToolFailures = 0
        var lastCallSig = ""
        var consecutiveRepeatCount = 0
        var lastExecutionResults: List<ToolExecutionResult> = emptyList()
        var cotSelfHealCount = 0
        while (!isMock && round < 12) {
            val nativeCalls = currentResponse.toolCalls.map { tc ->
                val argsObj = runCatching { JSONObject(tc.argumentsJson) }.getOrElse { JSONObject() }
                ParsedToolCall(toolName = tc.name, args = argsObj)
            }
            val xmlCalls = brainCore.extractToolCalls(finalRawText)
            val toolCalls = if (nativeCalls.isNotEmpty()) nativeCalls else xmlCalls
            if (toolCalls.isEmpty()) {
                if ((BrainOutputSanitizer.isLeakedChainOfThought(finalRawText) || (round > 0 && !BrainOutputSanitizer.hasProtocolReply(finalRawText))) && cotSelfHealCount < 2 && round < 10) {
                    cotSelfHealCount++
                    compactRawUiTreesInPlace(workingConversation, keepLatestIndex = workingConversation.lastIndex)
                    if (workingConversation.lastOrNull()?.sender == MessageSender.USER) {
                        workingConversation.add(ChatMessage(conversationId = convId, content = "[Incomplete turn: no tool_calls and no <zenith_reply> emitted]", sender = MessageSender.AI))
                    }
                    val ledgerSnapshot = if (completedStepsLog.isNotEmpty()) {
                        "\nExecuted Steps & Verification Ledger:\n" + completedStepsLog.joinToString("\n") { "- $it" }
                    } else ""
                    workingConversation.add(
                        ChatMessage(
                            conversationId = convId,
                            content = "[PROTOCOL]: Active User Task: \"$cleaned\"$ledgerSnapshot\nIf any required action (including return_to_zenith on failure or close_bar) is still pending, emit tool_calls directly NOW. Otherwise wrap ONLY your concise Master-facing reply in <zenith_reply>...</zenith_reply>.",
                            sender = MessageSender.USER
                        )
                    )
                    val healRequest = AIRequest(
                        conversation = workingConversation,
                        settings = effectiveSettings,
                        memoryContext = preparedBrain.retrievedMemories,
                        preparedSystemPrompt = preparedBrain.systemPrompt,
                        availableTools = if (round < 10) registeredToolSpecs else emptyList(),
                        activeUserTask = cleaned
                    )
                    val healed = aiProvider.generateReply(healRequest).getOrNull()
                    if (healed != null) {
                        currentResponse = healed
                        finalRawText = healed.text
                        round++
                        continue
                    }
                }
                break
            }
            val sig = toolCalls.joinToString("|") { "${it.toolName}:${it.args}" }
            if (sig == lastCallSig) {
                consecutiveRepeatCount++
                if (consecutiveRepeatCount >= 2) break
            } else {
                lastCallSig = sig
                consecutiveRepeatCount = 0
            }

            val executionResults = brainCore.executeToolCalls(toolCalls, convId)
            lastExecutionResults = executionResults
            val roundSig = toolCalls.joinToString("|") { "${it.toolName}:${it.args}" }
            val totalSameSigCount = (callSigCounts[roundSig] ?: 0) + 1
            callSigCounts[roundSig] = totalSameSigCount
            val allFailedThisRound = executionResults.all { it.status != ToolExecutionStatus.COMPLETED }
            consecutiveToolFailures = if (allFailedThisRound) consecutiveToolFailures + 1 else 0

            executionResults.forEach { r ->
                val tag = if (r.status == ToolExecutionStatus.COMPLETED) "Tool OK" else "Tool Failed"
                toolNotices.add("[$tag: ${r.toolName}] ${r.summary}")
            }

            executionResults.forEachIndexed { idxRes, r ->
                val isUnverified = r.summary.contains("[UNVERIFIED", ignoreCase = true)
                val st = when {
                    r.status != ToolExecutionStatus.COMPLETED -> "FAILED"
                    isUnverified -> "UNVERIFIED"
                    else -> "OK"
                }
                val callArgs = toolCalls.getOrNull(idxRes)?.args
                val actionPart = callArgs?.optString("action", "")?.trim().orEmpty()
                val targetPart = listOf("target", "text", "query", "setting", "value", "key")
                    .firstNotNullOfOrNull { k -> callArgs?.optString(k, "")?.trim()?.takeIf { it.isNotEmpty() } }
                    .orEmpty()
                    .take(44)
                val outcomeHeadline = r.summary
                    .substringBefore("[RAW_UI_TREE]")
                    .substringBefore("ACTIVE APP:")
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .take(2)
                    .joinToString(" | ")
                    .take(110)
                val detail = buildString {
                    append(r.toolName)
                    if (actionPart.isNotEmpty()) append(".").append(actionPart)
                    if (targetPart.isNotEmpty()) append("(\"").append(targetPart).append("\")")
                    append("[").append(st).append("]")
                    if (outcomeHeadline.isNotBlank()) append(" -> ").append(outcomeHeadline)
                }
                completedStepsLog.add(detail)
            }

            // Only capture compact interactive controls after open_android_app if the user requested another step!
            var launchedAppScreen = ""
            if (executionResults.any { it.toolName == "open_android_app" && it.status == ToolExecutionStatus.COMPLETED }) {
                kotlinx.coroutines.delay(850L)
                val svc = com.zenith.assistant.automation.ZenithAccessibilityService.instance
                if (svc != null) {
                    launchedAppScreen = svc.seeInteractiveControlsOnly(maxItems = 34)
                }
            }

            // Compact ALL prior raw UI trees before appending this round's live screen so only the newest tree stays full
            compactRawUiTreesInPlace(workingConversation, keepLatestIndex = -1)

            val assistantCallSummary = "[TOOL_CALL_DISPATCHED: ${toolCalls.joinToString(", ") { tc -> val a = tc.args.optString("action", "").trim(); val t = tc.args.optString("target", tc.args.optString("text", "")).trim().take(36); listOf(tc.toolName, a, t).filter { it.isNotEmpty() }.joinToString(":") }}]"
            workingConversation.add(ChatMessage(conversationId = convId, content = assistantCallSummary, sender = MessageSender.AI))
            workingConversation.add(
                ChatMessage(
                    conversationId = convId,
                    content = brainCore.formatToolResultsForBrain(
                        results = executionResults,
                        originalUserGoal = cleaned,
                        completedSteps = completedStepsLog,
                        extraScreenGraph = launchedAppScreen
                    ),
                    sender = MessageSender.USER
                )
            )

            val memoryMutated = executionResults.any { it.toolName.contains("memory", ignoreCase = true) }
            val refreshedBrain = if (memoryMutated) {
                brainCore.prepareContext(cleaned, effectiveSettings, extraSystemDirective = combinedSystemDirective)
            } else {
                preparedBrain
            }
            val followUpRequest = AIRequest(
                conversation = workingConversation.toList(),
                settings = effectiveSettings,
                memoryContext = refreshedBrain.retrievedMemories,
                preparedSystemPrompt = refreshedBrain.systemPrompt,
                availableTools = if (round < 11) registeredToolSpecs else emptyList(),
                activeUserTask = cleaned
            )

            val followUp = try {
                aiProvider.generateReply(followUpRequest)
            } catch (ce: CancellationException) {
                throw ce
            }

            if (followUp.isSuccess) {
                currentResponse = followUp.getOrThrow()
                finalRawText = currentResponse.text.ifBlank {
                    brainCore.buildFallbackVerifiedSummary(executionResults, cleaned, completedStepsLog)
                }
            } else {
                finalRawText = brainCore.buildFallbackVerifiedSummary(executionResults, cleaned, completedStepsLog)
                break
            }
            if (totalSameSigCount >= 3 || consecutiveRepeatCount >= 2 || consecutiveToolFailures >= 3) {
                val breakerConvo = buildFinalSummaryConversation(
                    convId = convId,
                    workingConversation = workingConversation,
                    originalUserGoal = cleaned,
                    completedStepsLog = completedStepsLog,
                    latestResults = executionResults
                )
                val summaryRequest = AIRequest(
                    conversation = breakerConvo,
                    settings = effectiveSettings,
                    memoryContext = refreshedBrain.retrievedMemories,
                    preparedSystemPrompt = refreshedBrain.systemPrompt,
                    availableTools = emptyList(),
                    activeUserTask = cleaned
                )
                val stopFinal = aiProvider.generateReply(summaryRequest).getOrNull()
                finalRawText = if (stopFinal != null && stopFinal.text.isNotBlank()) {
                    stopFinal.text
                } else {
                    brainCore.buildFallbackVerifiedSummary(executionResults, cleaned, completedStepsLog)
                }
                break
            }
            round++
        }
        if (!isMock) {
            val allowDiag = BrainOutputSanitizer.isDiagnosticDumpRequested(cleaned)
            val needsSummaryHeal = finalRawText.isBlank() ||
                finalRawText.trimStart().startsWith("Executed tool(s):") ||
                finalRawText.trimStart().startsWith("[TOOL_CALL_DISPATCHED:") ||
                (!allowDiag && (finalRawText.contains("ACTIVE APP:") || finalRawText.contains("[RAW_UI_TREE]"))) ||
                BrainOutputSanitizer.isLeakedChainOfThought(finalRawText) ||
                (round > 0 && !BrainOutputSanitizer.hasProtocolReply(finalRawText))
            if (needsSummaryHeal && lastExecutionResults.isNotEmpty()) {
                val summaryConvo = buildFinalSummaryConversation(
                    convId = convId,
                    workingConversation = workingConversation,
                    originalUserGoal = cleaned,
                    completedStepsLog = completedStepsLog,
                    latestResults = lastExecutionResults
                )
                val summaryReq = AIRequest(
                    conversation = summaryConvo,
                    settings = effectiveSettings,
                    memoryContext = preparedBrain.retrievedMemories,
                    preparedSystemPrompt = preparedBrain.systemPrompt,
                    availableTools = emptyList(),
                    activeUserTask = cleaned
                )
                val postLoopCleanFinal = aiProvider.generateReply(summaryReq).getOrNull()?.text.orEmpty()
                finalRawText = if (postLoopCleanFinal.isNotBlank()) {
                    postLoopCleanFinal
                } else {
                    brainCore.buildFallbackVerifiedSummary(lastExecutionResults, cleaned, completedStepsLog)
                }
            }
            val safeFallback = if (lastExecutionResults.isNotEmpty()) {
                brainCore.buildFallbackVerifiedSummary(lastExecutionResults, cleaned, completedStepsLog)
            } else {
                "Task check complete. Please let me know if you need anything else."
            }
            finalRawText = BrainOutputSanitizer.sanitizeFinalReply(
                raw = finalRawText,
                fallback = safeFallback,
                allowRawDiagnostics = allowDiag
            )
        }

        var processed = brainCore.processModelReply(
            rawModelText = finalRawText,
            userMessage = cleaned,
            conversationId = convId,
            settings = effectiveSettings
        )

        if (isMock && effectiveSettings.memoryEnabled && processed.lastSavedMemoryId == null) {
            val offlineRes = runOfflineFallbackExtraction(cleaned, convId)
            if (offlineRes != null) {
                processed = processed.copy(
                    memoryNotice = offlineRes.first,
                    lastSavedMemoryId = offlineRes.second
                )
            }
        }

        val combinedNotice = (toolNotices + listOfNotNull(processed.memoryNotice))
            .joinToString(" • ")
            .takeIf { it.isNotBlank() }

        val aiMessage = ChatMessage(
            conversationId = convId,
            content = processed.visibleText,
            sender = MessageSender.AI,
            createdAt = System.currentTimeMillis()
        )
        conversationDao.insertMessage(MessageEntity.fromDomain(aiMessage))
        conversationDao.touchConversation(convId, aiMessage.createdAt)

        return Result.success(
            SendMessageOutcome(
                aiMessage = aiMessage,
                memoryNotice = combinedNotice,
                autoSavedMemoryId = processed.lastSavedMemoryId,
                fallbackNotice = fallbackNotice
            )
        )
    }

    private fun compactRawUiTreesInPlace(
        messages: MutableList<ChatMessage>,
        keepLatestIndex: Int
    ) {
        for (idx in messages.indices) {
            if (idx == keepLatestIndex) continue
            val m = messages[idx]
            if (m.content.contains("[RAW_UI_TREE]") || m.content.contains("ACTIVE APP:")) {
                val compacted = com.zenith.assistant.ai.ConversationContextBuilder
                    .compactMessagePreservingSemantics(m.content, maxChars = 900)
                messages[idx] = m.copy(content = compacted)
            }
        }
    }

    private fun buildFinalSummaryConversation(
        convId: String,
        workingConversation: List<ChatMessage>,
        originalUserGoal: String,
        completedStepsLog: List<String>,
        latestResults: List<ToolExecutionResult>
    ): List<ChatMessage> {
        val compactedHistory = workingConversation.mapIndexed { idx, msg ->
            if (msg.content.contains("[RAW_UI_TREE]") || msg.content.contains("ACTIVE APP:")) {
                val keepLimit = if (idx == workingConversation.lastIndex) 1_400 else 750
                msg.copy(
                    content = com.zenith.assistant.ai.ConversationContextBuilder
                        .compactMessagePreservingSemantics(msg.content, maxChars = keepLimit)
                )
            } else msg
        }.toMutableList()

        // Ensure strict alternating assistant/user role structure before appending the report prompt
        if (compactedHistory.lastOrNull()?.sender == MessageSender.USER) {
            compactedHistory.add(
                ChatMessage(
                    conversationId = convId,
                    content = "[AUTOMATION_LOOP_HANDOFF: Tool execution finished; preparing verified report for Master.]",
                    sender = MessageSender.AI
                )
            )
        }

        val stepsSection = if (completedStepsLog.isNotEmpty()) {
            completedStepsLog.joinToString("\n") { "- $it" }
        } else {
            "- No verified tool actions completed."
        }
        val latestSemanticState = latestResults.mapNotNull { r ->
            r.summary
                .substringBefore("[RAW_UI_TREE]")
                .substringBefore("ACTIVE APP:")
                .trim()
                .take(450)
                .takeIf { it.isNotBlank() }
        }.joinToString("\n")

        val reportPrompt = buildString {
            appendLine("[FINAL REPORT INSTRUCTION]: Do NOT call any tools.")
            appendLine("Original User Task: \"$originalUserGoal\"")
            appendLine("Executed Steps & Verification Results:")
            appendLine(stepsSection)
            if (latestSemanticState.isNotBlank()) {
                appendLine("Latest Verified Screen/Tool State:")
                appendLine(latestSemanticState)
            }
            append("Summarize clearly in plain human-readable language inside <zenith_reply>...</zenith_reply> what was completed, what failed or remains incomplete, and the exact reason. Do NOT output raw UI trees or node IDs.")
        }.trim()

        compactedHistory.add(
            ChatMessage(
                conversationId = convId,
                content = reportPrompt,
                sender = MessageSender.USER
            )
        )
        return compactedHistory
    }

    private suspend fun persistAndFail(convId: String, error: Throwable): Result<SendMessageOutcome> {
        val errorText = error.localizedMessage ?: "Unable to reach AI provider."
        val errorMsg = ChatMessage(
            conversationId = convId,
            content = errorText,
            sender = MessageSender.AI,
            createdAt = System.currentTimeMillis(),
            isError = true
        )
        conversationDao.insertMessage(MessageEntity.fromDomain(errorMsg))
        return Result.failure(error)
    }

    private suspend fun runOfflineFallbackExtraction(
        userText: String,
        convId: String
    ): Pair<String, String?>? {
        return when (val extracted = memoryExtractor.analyzeUserMessage(userText)) {
            is ExtractionResult.BlockedSensitive -> extracted.reason to null
            is ExtractionResult.ForgetRequest -> {
                val removed = memoryManager.forgetMatching(extracted.targetQuery)
                "Forgot $removed matching memory item(s)." to null
            }
            is ExtractionResult.Candidate -> {
                val saveRes = memoryManager.saveMemory(
                    content = extracted.content,
                    category = extracted.category,
                    importance = extracted.importance,
                    sourceConversationId = convId,
                    tags = extracted.tags
                )
                if (saveRes.outcome == SaveOutcome.CREATED || saveRes.outcome == SaveOutcome.UPDATED_EXISTING) {
                    "Saved (${extracted.category.displayName}): ${extracted.content}" to saveRes.memory?.id
                } else null
            }
            ExtractionResult.None -> null
        }
    }

    suspend fun clearCurrentConversation() {
        val convId = ensureActiveConversation()
        conversationDao.clearMessages(convId)
        insertWelcomeMessage(convId)
    }

    private suspend fun createConversationInternal(): String {
        val conversation = Conversation(title = "New Conversation")
        conversationDao.upsertConversation(ConversationEntity.fromDomain(conversation))
        insertWelcomeMessage(conversation.id)
        _activeConversationId.value = conversation.id
        return conversation.id
    }

    private suspend fun insertWelcomeMessage(conversationId: String) {
        val welcome = ChatMessage(
            conversationId = conversationId,
            content = "Welcome to ZENITH. Type a message or tap the microphone to talk.",
            sender = MessageSender.AI
        )
        conversationDao.insertMessage(MessageEntity.fromDomain(welcome))
    }
}
