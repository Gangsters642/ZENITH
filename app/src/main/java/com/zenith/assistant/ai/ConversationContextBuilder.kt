package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MemoryItem
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.domain.model.ProviderProfile

data class ApiChatMessage(
    val role: String,
    val content: String
)

object ModelContextBudget {

    fun estimateContextWindowTokens(profile: ProviderProfile?): Int {
        if (profile == null) return 16_384
        parseJsonIntField(
            profile.customConfigJson,
            listOf("context_window", "max_context_tokens", "context_length", "num_ctx")
        )?.let { return it.coerceIn(2_048, 2_000_000) }

        val model = profile.modelName.lowercase().trim()
        return when {
            model.contains("gemini-3") || model.contains("gemini-2") || model.contains("gemini-1.5") -> 128_000
            model.contains("claude-4") || model.contains("claude-3") || model.contains("sonnet") || model.contains("opus") || model.contains("haiku") -> 128_000
            model.contains("gpt-5") || model.contains("gpt-4.1") || model.contains("gpt-4o") || model.startsWith("o1") || model.startsWith("o3") || model.startsWith("o4") -> 128_000
            model.contains("deepseek") -> 64_000
            model.contains("llama-3.3") || model.contains("llama-3.2") || model.contains("llama-3.1") || model.contains("qwen") || model.contains("mistral") || model.contains("mixtral") -> 32_000
            model.contains("llama3") || model.contains("llama-3") || model.contains("gemma") || model.contains("phi") -> 8_192
            model.contains("gpt-3.5") || model.contains("gpt-4") -> 8_192
            else -> 16_384
        }
    }

    fun parseMaxOutputTokens(profile: ProviderProfile?): Int {
        if (profile == null) return 1_024
        return parseJsonIntField(
            profile.customConfigJson,
            listOf("max_tokens", "max_completion_tokens", "maxOutputTokens")
        ) ?: 1_024
    }

    fun computeHistoryCharBudget(
        profile: ProviderProfile?,
        systemPromptChars: Int,
        toolsSchemaChars: Int,
        fallbackMaxContextChars: Int
    ): Int {
        if (profile == null) {
            val effectiveCap = maxOf(fallbackMaxContextChars, systemPromptChars + toolsSchemaChars + 4_000)
            return (effectiveCap - systemPromptChars - toolsSchemaChars).coerceIn(1_500, 32_000)
        }
        val contextTokens = estimateContextWindowTokens(profile)
        val outputTokens = parseMaxOutputTokens(profile).coerceAtMost(contextTokens / 2)
        val usableInputTokens = ((contextTokens - outputTokens) * 0.85).toInt().coerceAtLeast(512)
        // Conservative 3 chars/token ratio keeps Roman Urdu + JSON payloads safely inside provider limits
        val totalInputCharCapacity = (usableInputTokens * 3).coerceAtMost(96_000)
        val remaining = totalInputCharCapacity - systemPromptChars - toolsSchemaChars
        // For tiny context windows, keep strictly bounded to provider capacity while reserving space for active task
        val minTaskFloor = (totalInputCharCapacity / 4).coerceIn(600, 3_500)
        return remaining.coerceAtLeast(minTaskFloor).coerceAtMost(48_000)
    }

    private fun parseJsonIntField(json: String, keys: List<String>): Int? {
        if (json.isBlank()) return null
        for (key in keys) {
            val match = Regex("\"$key\"\\s*:\\s*(\\d+)").find(json)
            val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (parsed != null && parsed > 0) return parsed
        }
        return null
    }
}

class ConversationContextBuilder(
    private val defaultMaxHistoryMessages: Int = 16,
    private val maxContextChars: Int = 16_000
) {
    fun buildMessages(
        request: AIRequest,
        profile: ProviderProfile? = null
    ): List<ApiChatMessage> {
        val systemPrompt = request.preparedSystemPrompt
            ?.takeIf { it.isNotBlank() }
            ?: ZenithSystemPrompt.build(
                memoryContext = request.memoryContext,
                customOverride = request.settings.customSystemPrompt
            )
        val limit = request.settings.contextMessageLimit.coerceIn(4, 30)
        val toolsChars = request.availableTools.sumOf {
            it.name.length + it.description.length + it.parametersSchemaJson.length + 32
        }
        val historyCharBudget = ModelContextBudget.computeHistoryCharBudget(
            profile = profile,
            systemPromptChars = systemPrompt.length,
            toolsSchemaChars = toolsChars,
            fallbackMaxContextChars = maxContextChars
        )
        return buildInternal(
            conversation = request.conversation,
            systemPrompt = systemPrompt,
            maxHistoryMessages = limit,
            excludeMockMessages = true,
            historyCharBudget = historyCharBudget,
            explicitActiveTask = request.activeUserTask?.trim()?.takeIf { it.isNotEmpty() }
        )
    }

    fun buildMessages(
        conversation: List<ChatMessage>,
        memoryContext: List<MemoryItem> = emptyList()
    ): List<ApiChatMessage> {
        val systemPrompt = ZenithSystemPrompt.build(memoryContext)
        val historyCharBudget = ModelContextBudget.computeHistoryCharBudget(
            profile = null,
            systemPromptChars = systemPrompt.length,
            toolsSchemaChars = 0,
            fallbackMaxContextChars = maxContextChars
        )
        return buildInternal(
            conversation = conversation,
            systemPrompt = systemPrompt,
            maxHistoryMessages = defaultMaxHistoryMessages,
            excludeMockMessages = true,
            historyCharBudget = historyCharBudget,
            explicitActiveTask = null
        )
    }

    private fun buildInternal(
        conversation: List<ChatMessage>,
        systemPrompt: String,
        maxHistoryMessages: Int,
        excludeMockMessages: Boolean,
        historyCharBudget: Int,
        explicitActiveTask: String?
    ): List<ApiChatMessage> {
        val validMessages = conversation.filter { msg ->
            !msg.isError &&
                msg.content.isNotBlank() &&
                !isSyntheticWelcome(msg) &&
                (!excludeMockMessages || !isOldMockOutput(msg))
        }

        val activeTaskIdx = findActiveUserTaskIndex(validMessages, explicitActiveTask)
        val activeTaskText = when {
            activeTaskIdx >= 0 -> validMessages[activeTaskIdx].content.trim()
            !explicitActiveTask.isNullOrBlank() -> explicitActiveTask
            else -> null
        }

        // Reserve guaranteed space for the active user task so oversized tool dumps can never evict it
        val reservedForActiveTask = if (activeTaskText != null) {
            activeTaskText.length.coerceAtMost((historyCharBudget / 3).coerceAtLeast(240))
        } else 0

        var remainingBudget = (historyCharBudget - reservedForActiveTask).coerceAtLeast(300)
        val selectedByIndex = linkedMapOf<Int, ApiChatMessage>()
        var activeTaskIncluded = false

        for (idx in validMessages.lastIndex downTo 0) {
            val slotsUsed = selectedByIndex.size
            val needActiveSlot = activeTaskIdx >= 0 && !activeTaskIncluded
            val maxAllowedNow = if (needActiveSlot && idx != activeTaskIdx) {
                (maxHistoryMessages - 1).coerceAtLeast(1)
            } else {
                maxHistoryMessages
            }

            if (idx != activeTaskIdx && slotsUsed >= maxAllowedNow) {
                if (!needActiveSlot) break
                continue
            }

            val msg = validMessages[idx]
            val role = if (msg.sender == MessageSender.USER) "user" else "assistant"
            val rawContent = msg.content.trim()

            if (idx == activeTaskIdx) {
                val allowedForTask = (reservedForActiveTask + remainingBudget).coerceAtLeast(240)
                val boundedTask = if (rawContent.length > allowedForTask) {
                    rawContent.take(allowedForTask)
                } else {
                    rawContent
                }
                selectedByIndex[idx] = ApiChatMessage(role = role, content = boundedTask)
                val overflow = (boundedTask.length - reservedForActiveTask).coerceAtLeast(0)
                remainingBudget = (remainingBudget - overflow).coerceAtLeast(0)
                activeTaskIncluded = true
                continue
            }

            if (rawContent.length <= remainingBudget) {
                selectedByIndex[idx] = ApiChatMessage(role = role, content = rawContent)
                remainingBudget -= rawContent.length
            } else if (remainingBudget >= 280) {
                // Compact oversized tool output / RAW_UI_TREE instead of breaking and dropping earlier context
                val compacted = compactMessagePreservingSemantics(rawContent, remainingBudget)
                selectedByIndex[idx] = ApiChatMessage(role = role, content = compacted)
                remainingBudget = (remainingBudget - compacted.length).coerceAtLeast(0)
            } else if (!needActiveSlot) {
                break
            }
        }

        val ordered = selectedByIndex.entries
            .sortedBy { it.key }
            .map { it.value }
            .toMutableList()

        if (!activeTaskIncluded && !explicitActiveTask.isNullOrBlank()) {
            ordered.add(0, ApiChatMessage(role = "user", content = explicitActiveTask))
        }

        val roleNormalized = normalizeSyntheticRoles(ordered)

        val result = mutableListOf(ApiChatMessage(role = "system", content = systemPrompt))
        result.addAll(roleNormalized)
        return result
    }

    private fun findActiveUserTaskIndex(
        messages: List<ChatMessage>,
        explicitActiveTask: String?
    ): Int {
        if (!explicitActiveTask.isNullOrBlank()) {
            for (i in messages.lastIndex downTo 0) {
                val m = messages[i]
                if (m.sender == MessageSender.USER && m.content.trim() == explicitActiveTask) {
                    return i
                }
            }
        }
        for (i in messages.lastIndex downTo 0) {
            val m = messages[i]
            if (m.sender == MessageSender.USER && !isSyntheticAgentPrompt(m.content)) {
                return i
            }
        }
        return -1
    }

    private fun normalizeSyntheticRoles(messages: List<ApiChatMessage>): List<ApiChatMessage> {
        if (messages.size <= 1) return messages
        val out = mutableListOf<ApiChatMessage>()
        for (msg in messages) {
            val prev = out.lastOrNull()
            if (prev != null && prev.role == "user" && msg.role == "user" && isSyntheticAgentPrompt(msg.content)) {
                out.add(ApiChatMessage(role = "assistant", content = "[Agent state checkpoint: processing verified tool output.]"))
            }
            out.add(msg)
        }
        return out
    }

    private fun isSyntheticAgentPrompt(content: String): Boolean {
        val t = content.trimStart()
        return t.startsWith("[ZENITH_TOOL_RESULTS]") ||
            t.startsWith("[PROTOCOL]") ||
            t.startsWith("[FINAL REPORT INSTRUCTION]")
    }

    private fun isSyntheticWelcome(msg: ChatMessage): Boolean {
        return msg.sender == MessageSender.AI &&
            msg.content.startsWith("Welcome to ZENITH.")
    }

    private fun isOldMockOutput(msg: ChatMessage): Boolean {
        return msg.sender == MessageSender.AI &&
            (msg.content.startsWith("[Mock Mode") || msg.content.contains("same canned mode", ignoreCase = true))
    }

    companion object {
        /**
         * Compacts oversized messages (especially [RAW_UI_TREE] dumps) while preserving
         * completed/failed step ledgers, verification notes, semantic App/Screen/Key Targets,
         * and the active Master goal directive.
         */
        fun compactMessagePreservingSemantics(content: String, maxChars: Int): String {
            if (content.length <= maxChars) return content
            if (maxChars < 120) return content.take(maxChars)

            val hasRawTree = content.contains("[RAW_UI_TREE]") || content.contains("ACTIVE APP:")
            if (hasRawTree) {
                val treeMarker = if (content.contains("[RAW_UI_TREE]")) "[RAW_UI_TREE]" else "ACTIVE APP:"
                val goalMarker = "--- ACTIVE MASTER GOAL"
                val prefix = content.substringBefore(treeMarker).trim()
                val afterTree = content.substringAfter(treeMarker, "")
                val rawTreeBody = if (afterTree.contains(goalMarker)) {
                    afterTree.substringBefore(goalMarker).trim()
                } else {
                    afterTree.trim()
                }
                val footer = if (content.contains(goalMarker)) {
                    goalMarker + content.substringAfter(goalMarker)
                } else ""

                val overhead = 44
                val reservedFooter = footer.length.coerceAtMost((maxChars * 0.30).toInt())
                val boundedFooter = if (footer.length > reservedFooter) footer.take(reservedFooter) else footer
                val budgetForPrefix = (maxChars - boundedFooter.length - overhead).coerceAtLeast(100)

                val boundedPrefix = if (prefix.length > budgetForPrefix) {
                    prefix.take(budgetForPrefix)
                } else {
                    prefix
                }

                val remainingForControls = maxChars - boundedPrefix.length - boundedFooter.length - overhead
                val compactControls = if (remainingForControls >= 80 && rawTreeBody.isNotBlank()) {
                    val keyLines = rawTreeBody.lines().filter { line ->
                        val l = line.trim()
                        l.startsWith("ACTIVE APP:") || l.startsWith("TOP:") || l.startsWith("BOT:") || l.startsWith("MAIN:")
                    }.joinToString("\n")
                    val snippet = keyLines.ifBlank { rawTreeBody }.take(remainingForControls)
                    "\n[COMPACT_UI_CONTROLS]\n$snippet\n[raw UI tree compacted]"
                } else {
                    "\n[raw UI tree compacted — semantic state preserved]"
                }

                return buildString {
                    append(boundedPrefix)
                    append(compactControls)
                    if (boundedFooter.isNotBlank()) {
                        append("\n\n")
                        append(boundedFooter)
                    }
                }.take(maxChars).trim()
            }

            val headChars = (maxChars * 0.65).toInt().coerceAtLeast(60)
            val tailChars = (maxChars - headChars - 26).coerceAtLeast(30)
            return content.take(headChars).trimEnd() + "\n...[trimmed for budget]...\n" + content.takeLast(tailChars).trimStart()
        }
    }
}
