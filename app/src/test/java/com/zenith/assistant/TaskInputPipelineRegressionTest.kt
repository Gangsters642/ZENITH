package com.zenith.assistant

import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.AIResponse
import com.zenith.assistant.ai.AIToolCall
import com.zenith.assistant.ai.ConversationContextBuilder
import com.zenith.assistant.ai.ModelContextBudget
import com.zenith.assistant.ai.adapters.OpenAICompatibleAdapter
import com.zenith.assistant.brain.ZenithBrainCore
import com.zenith.assistant.brain.tools.BrainToolCallParser
import com.zenith.assistant.brain.tools.RegisteredTool
import com.zenith.assistant.brain.tools.ToolExecutionContext
import com.zenith.assistant.brain.tools.ToolExecutionResult
import com.zenith.assistant.brain.tools.ToolExecutionStatus
import com.zenith.assistant.brain.tools.ZenithAppToolsRegistrar
import com.zenith.assistant.brain.tools.ZenithToolRegistry
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.local.ConversationDao
import com.zenith.assistant.data.local.ConversationEntity
import com.zenith.assistant.data.local.MemoryDao
import com.zenith.assistant.data.local.MemoryEntity
import com.zenith.assistant.data.local.MessageEntity
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
import com.zenith.assistant.memory.MemoryManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskInputPipelineRegressionTest {

    private class InMemoryDao : MemoryDao {
        private val store = MutableStateFlow<List<MemoryEntity>>(emptyList())
        override fun observeAllMemories(): Flow<List<MemoryEntity>> = store
        override fun observeMemoryCount(): Flow<Int> = store.map { it.size }
        override suspend fun getAllMemories(): List<MemoryEntity> = store.value
        override suspend fun getMemoryById(id: String): MemoryEntity? = store.value.firstOrNull { it.id == id }
        override suspend fun getMemoriesByCategory(category: MemoryCategory): List<MemoryEntity> =
            store.value.filter { it.category == category }
        override suspend fun getRecentMemories(limit: Int): List<MemoryEntity> = store.value.take(limit)
        override suspend fun getImportantMemories(minImportance: Int, limit: Int): List<MemoryEntity> =
            store.value.filter { it.importance >= minImportance }.take(limit)
        override suspend fun searchMemories(query: String): List<MemoryEntity> =
            if (query.isBlank()) store.value
            else store.value.filter {
                it.content.contains(query, ignoreCase = true) || it.tagsCsv.contains(query, ignoreCase = true)
            }
        override suspend fun insertMemory(memory: MemoryEntity) {
            store.value = store.value.filterNot { it.id == memory.id } + memory
        }
        override suspend fun updateMemory(memory: MemoryEntity) = insertMemory(memory)
        override suspend fun deleteMemoryById(id: String) {
            store.value = store.value.filterNot { it.id == id }
        }
        override suspend fun clearAllMemories() { store.value = emptyList() }
    }

    private class InMemoryConvDao : ConversationDao {
        private val convs = MutableStateFlow<List<ConversationEntity>>(emptyList())
        private val msgs = MutableStateFlow<List<MessageEntity>>(emptyList())
        override fun observeConversations(): Flow<List<ConversationEntity>> = convs
        override suspend fun getAllConversations(): List<ConversationEntity> = convs.value
        override suspend fun getConversationById(conversationId: String): ConversationEntity? =
            convs.value.firstOrNull { it.id == conversationId }
        override suspend fun upsertConversation(conversation: ConversationEntity) {
            convs.value = convs.value.filterNot { it.id == conversation.id } + conversation
        }
        override suspend fun updateConversationTitle(conversationId: String, title: String, updatedAt: Long) {}
        override suspend fun touchConversation(conversationId: String, updatedAt: Long) {}
        override suspend fun deleteConversation(conversationId: String) {
            convs.value = convs.value.filterNot { it.id == conversationId }
            msgs.value = msgs.value.filterNot { it.conversationId == conversationId }
        }
        override fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
            msgs.map { list -> list.filter { it.conversationId == conversationId }.sortedBy { it.createdAt } }
        override suspend fun getMessages(conversationId: String): List<MessageEntity> =
            msgs.value.filter { it.conversationId == conversationId }.sortedBy { it.createdAt }
        override suspend fun insertMessage(message: MessageEntity) {
            msgs.value = msgs.value.filterNot { it.id == message.id } + message
        }
        override suspend fun clearMessages(conversationId: String) {
            msgs.value = msgs.value.filterNot { it.conversationId == conversationId }
        }
    }

    private val rizwanTask =
        "WhatsApp kholo then rizwan ka chat kholo jo uss ne last message kya hai uss per thumbs up ka react ker du ok jaldi kro"

    private fun makeOversizedRawUiTreeDump(screenLabel: String = "WhatsApp > Chats"): String {
        val fakeRows = (1..65).joinToString(" | ") { idx ->
            "[$idx]Contact Row $idx preview message text yesterday 10:4$idx PM<TAP>"
        }
        return buildString {
            appendLine("Opened WhatsApp.")
            appendLine("App: WhatsApp (com.whatsapp)")
            appendLine("Screen: $screenLabel")
            appendLine("Key Targets: [1] Search, [2] More options(3-dot), [4] Rizwan")
            appendLine("[RAW_UI_TREE]")
            appendLine("ACTIVE APP: com.whatsapp")
            appendLine("TOP: [1]Search<TAP> | [2]More options(3-dot)<3-DOT>")
            appendLine("MAIN: [4]Rizwan<TAP> | $fakeRows")
            appendLine("BOT: [66]Chats<TAP> | [67]Updates<TAP>")
        }.trim()
    }

    private fun deepSeekProfile(): ProviderProfile = ProviderProfile(
        displayName = "DeepSeek",
        providerType = ProviderType.DEEPSEEK,
        baseUrl = "https://api.deepseek.com/v1",
        endpointPath = "/chat/completions",
        modelName = "deepseek-chat",
        customConfigJson = """{"temperature":0.4,"max_tokens":1024}"""
    )

    private fun small4kProfile(): ProviderProfile = ProviderProfile(
        displayName = "Small4K",
        providerType = ProviderType.OPENAI,
        baseUrl = "https://example.local/v1",
        endpointPath = "/chat/completions",
        modelName = "tiny-4k-local",
        customConfigJson = """{"context_window":4096,"max_tokens":1024}"""
    )

    @Test
    fun regression_followUp_heal_and_summaryConvo_preserveOriginalTaskAndExecutionFactsInSerializedPayload() = runTest {
        val memDao = InMemoryDao()
        val convDao = InMemoryConvDao()
        val manager = MemoryManager(memDao)
        val registry = ZenithToolRegistry()
        val realBuilder = ConversationContextBuilder()
        val adapter = OpenAICompatibleAdapter(contextBuilder = realBuilder)
        val profile = deepSeekProfile()

        var toolCallNum = 0
        registry.register(
            RegisteredTool(
                name = "android_agent",
                purpose = "Universal Android automation agent",
                inputSchema = """{"action":"open_app","target":"WhatsApp"}""",
                handler = { args, _ ->
                    toolCallNum++
                    val act = args.optString("action")
                    val tgt = args.optString("target")
                    if (act == "open_app") {
                        ToolExecutionResult(
                            toolName = "android_agent",
                            status = ToolExecutionStatus.COMPLETED,
                            summary = makeOversizedRawUiTreeDump("WhatsApp > Chats")
                        )
                    } else {
                        ToolExecutionResult(
                            toolName = "android_agent",
                            status = ToolExecutionStatus.FAILED,
                            summary = "Could not locate \"$tgt\" on screen.\nApp: WhatsApp (com.whatsapp)\nScreen: WhatsApp > Chats\nKey Targets: [1] Search, [4] Rizwan\n[RAW_UI_TREE]\nACTIVE APP: com.whatsapp\nTOP: [1]Search<TAP>"
                        )
                    }
                }
            )
        )

        val brain = ZenithBrainCore(manager, toolRegistry = registry)
        val capturedPayloads = mutableListOf<Pair<String, String>>()
        var providerTurn = 0

        val provider = object : AIProvider {
            override suspend fun generateReply(request: AIRequest): Result<AIResponse> {
                providerTurn++
                val built = realBuilder.buildMessages(request, profile)
                val payloadJson = adapter.buildChatPayload(profile, built, request.availableTools).toString()

                // Verify strict non-isolated role structure: no synthetic user prompt directly after another user prompt
                for (i in 1 until built.size) {
                    val prev = built[i - 1]
                    val cur = built[i]
                    val isConsecutiveSynthetic = prev.role == "user" && cur.role == "user" &&
                        (cur.content.startsWith("[FINAL REPORT INSTRUCTION]") || cur.content.startsWith("[PROTOCOL]"))
                    assertFalse("Synthetic user prompt must not directly follow another user message", isConsecutiveSynthetic)
                }

                val stage = when {
                    built.any { it.content.contains("[FINAL REPORT INSTRUCTION]") } -> "summaryConvo"
                    built.any { it.content.contains("[PROTOCOL]") } -> "healRequest"
                    built.any { it.content.contains("[ZENITH_TOOL_RESULTS]") } -> "followUpRequest"
                    else -> "firstRequest"
                }
                capturedPayloads.add(stage to payloadJson)

                // Every single API turn MUST retain the original active user task!
                assertTrue(
                    "Stage $stage dropped original WhatsApp/Rizwan task from serialized API payload!",
                    payloadJson.contains(rizwanTask)
                )

                return when (providerTurn) {
                    // Turn 1 (firstRequest): open WhatsApp
                    1 -> Result.success(
                        AIResponse(
                            text = """<zenith_tool_call>{"tool":"android_agent","args":{"action":"open_app","target":"WhatsApp"}}</zenith_tool_call>""",
                            modelUsed = "deepseek-chat"
                        )
                    )
                    // Turn 2 (followUpRequest): attempt tapping Rizwan (simulated failure to test failed step preservation)
                    2 -> {
                        assertTrue("followUpRequest must retain semantic App/Screen info", payloadJson.contains("Screen: WhatsApp > Chats"))
                        assertTrue("followUpRequest must retain completed open_app step", payloadJson.contains("android_agent.open_app"))
                        Result.success(
                            AIResponse(
                                text = """<zenith_tool_call>{"tool":"android_agent","args":{"action":"tap_text","target":"Rizwan"}}</zenith_tool_call>""",
                                modelUsed = "deepseek-chat"
                            )
                        )
                    }
                    // Turn 3 (followUpRequest after tap failure): emit un-enveloped blank/thought to force healRequest!
                    3 -> Result.success(AIResponse(text = "<think>Checking what happened...</think>", modelUsed = "deepseek-chat"))
                    // Turn 4 (healRequest): return raw dump without <zenith_reply> to trigger final summaryConvo!
                    4 -> {
                        assertTrue("healRequest must preserve original user task", payloadJson.contains(rizwanTask))
                        assertTrue("healRequest must preserve failed tap step", payloadJson.contains("FAILED"))
                        Result.success(AIResponse(text = "ACTIVE APP: com.whatsapp", modelUsed = "deepseek-chat"))
                    }
                    // Turn 5 (healRequest 2): return empty to exit loop into summaryConvo
                    5 -> Result.success(AIResponse(text = "", modelUsed = "deepseek-chat"))
                    // Turn 6 (summaryConvo): verify serialized payload has task + completed + failed steps, then reply cleanly
                    else -> {
                        assertTrue("summaryConvo must contain original user task", payloadJson.contains(rizwanTask))
                        assertTrue("summaryConvo must preserve completed open_app step", payloadJson.contains("android_agent.open_app"))
                        assertTrue("summaryConvo must preserve failed tap_text step", payloadJson.contains("FAILED"))
                        assertTrue("summaryConvo must preserve semantic screen info", payloadJson.contains("App: WhatsApp"))
                        Result.success(
                            AIResponse(
                                text = "<zenith_reply>WhatsApp khul gaya tha, lekin Rizwan ki chat screen par nahi mili is liye thumbs up react nahi ho saka.</zenith_reply>",
                                modelUsed = "deepseek-chat"
                            )
                        )
                    }
                }
            }

            override suspend fun testConnection(settings: AppSettings) = Result.success("OK")
        }

        val repo = ChatRepository(provider, convDao, manager, injectMemoryIntoPrompt = false, brainCore = brain)
        val outcome = repo.sendMessage(rizwanTask, AppSettings()).getOrThrow()

        val stagesSeen = capturedPayloads.map { it.first }
        assertTrue("Expected followUpRequest stage to be tested, saw: $stagesSeen", "followUpRequest" in stagesSeen)
        assertTrue("Expected healRequest stage to be tested, saw: $stagesSeen", "healRequest" in stagesSeen)
        assertTrue("Expected summaryConvo stage to be tested, saw: $stagesSeen", "summaryConvo" in stagesSeen)
        assertFalse("Final reply must not leak raw ACTIVE APP dump", outcome.aiMessage.content.contains("ACTIVE APP:"))
        assertTrue("Final reply must reflect real task outcome", outcome.aiMessage.content.contains("Rizwan"))
    }

    @Test
    fun dynamicModelBudget_respectsSmall4kLimitAndStillPreservesActiveTask() {
        val builder = ConversationContextBuilder()
        val smallProfile = small4kProfile()
        val largeProfile = deepSeekProfile()

        val smallBudget = ModelContextBudget.computeHistoryCharBudget(
            profile = smallProfile,
            systemPromptChars = 3_500,
            toolsSchemaChars = 1_000,
            fallbackMaxContextChars = 16_000
        )
        val largeBudget = ModelContextBudget.computeHistoryCharBudget(
            profile = largeProfile,
            systemPromptChars = 3_500,
            toolsSchemaChars = 1_000,
            fallbackMaxContextChars = 16_000
        )

        // Dynamic budget must scale down for a 4K model (never blindly using 14k-16k!)
        assertTrue("4K model budget ($smallBudget) must be well below 10,000 chars", smallBudget < 10_000)
        assertTrue("64K model budget ($largeBudget) should exceed 4K model budget ($smallBudget)", largeBudget > smallBudget)

        // Even under tight 4K budget with a 5,000-char RAW_UI_TREE + FINAL REPORT INSTRUCTION, active task survives
        val convo = listOf(
            ChatMessage(content = rizwanTask, sender = MessageSender.USER),
            ChatMessage(content = "[TOOL_CALL_DISPATCHED: android_agent:open_app:WhatsApp]", sender = MessageSender.AI),
            ChatMessage(content = "[ZENITH_TOOL_RESULTS]\nCompleted steps so far: android_agent.open_app(\"WhatsApp\")[OK]\n" + makeOversizedRawUiTreeDump(), sender = MessageSender.USER),
            ChatMessage(content = "[AUTOMATION_LOOP_HANDOFF]", sender = MessageSender.AI),
            ChatMessage(content = "[FINAL REPORT INSTRUCTION]: Summarize cleanly.", sender = MessageSender.USER)
        )
        val req = AIRequest(
            conversation = convo,
            settings = AppSettings(),
            preparedSystemPrompt = "S".repeat(3_500),
            availableTools = emptyList(),
            activeUserTask = rizwanTask
        )

        val built = builder.buildMessages(req, smallProfile)
        val allContent = built.joinToString("\n") { "${it.role}: ${it.content}" }
        val historyCharsUsed = built.drop(1).sumOf { it.content.length }

        assertTrue("Active user task must survive tight 4K context budget", allContent.contains(rizwanTask))
        assertTrue("Semantic screen info must survive RAW_UI_TREE compaction", allContent.contains("Screen: WhatsApp > Chats"))
        val smallBudgetNoTools = ModelContextBudget.computeHistoryCharBudget(
            profile = smallProfile,
            systemPromptChars = 3_500,
            toolsSchemaChars = 0,
            fallbackMaxContextChars = 16_000
        )
        assertTrue("Adding tool schemas must reduce available history budget", smallBudget < smallBudgetNoTools)
        assertTrue("Compacted history ($historyCharsUsed) must stay bounded near 4K budget ($smallBudgetNoTools)", historyCharsUsed <= smallBudgetNoTools + 200)
    }
}

