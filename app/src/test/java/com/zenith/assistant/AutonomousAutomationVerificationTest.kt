package com.zenith.assistant

import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.AIResponse
import com.zenith.assistant.ai.AIToolCall
import com.zenith.assistant.ai.adapters.OpenAICompatibleAdapter
import com.zenith.assistant.automation.AgentStepLog
import com.zenith.assistant.automation.AgentTaskState
import com.zenith.assistant.automation.AutomationSafetyGate
import com.zenith.assistant.automation.SafetyVerdict
import com.zenith.assistant.automation.SemanticScreenInterpreter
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
import com.zenith.assistant.domain.model.MemoryCategory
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

class AutonomousAutomationVerificationTest {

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

    private data class StepTrace(
        val task: String,
        val initialScreen: String,
        val steps: MutableList<AgentStepLog> = mutableListOf(),
        var finalStatus: AgentTaskState = AgentTaskState.RECEIVED,
        var finalUserOutput: String = ""
    )

    private suspend fun runSimulatedAgentTask(
        taskPrompt: String,
        initialScreen: String,
        scriptedTurns: List<Pair<String, String>>
    ): StepTrace {
        val trace = StepTrace(task = taskPrompt, initialScreen = initialScreen)
        val memDao = InMemoryDao()
        val convDao = InMemoryConvDao()
        val manager = MemoryManager(memDao)
        val registry = ZenithToolRegistry()

        var stepIdx = 0
        registry.register(
            RegisteredTool(
                name = "android_agent",
                purpose = "Simulated Android automation tool",
                inputSchema = "{}",
                handler = { args, _ ->
                    val action = args.optString("action")
                    val target = args.optString("target", args.optString("id", ""))
                    val screenOut = scriptedTurns.getOrNull(stepIdx)?.second ?: "App: ZENITH\nScreen: Home"
                    stepIdx++
                    val log = AgentStepLog(
                        stepNumber = stepIdx,
                        taskState = AgentTaskState.VERIFYING,
                        objective = "$action -> $target",
                        selectedTarget = target,
                        actionDispatched = "android_agent($action, $target)",
                        executionResult = "Executed $action($target)",
                        verificationResult = "Verified screen transition",
                        screenChanged = true,
                        newScreenSummary = screenOut.substringBefore("[RAW_UI_TREE]").trim()
                    )
                    trace.steps.add(log)
                    ToolExecutionResult(
                        toolName = "android_agent",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = screenOut
                    )
                }
            )
        )

        val brain = ZenithBrainCore(manager, toolRegistry = registry)
        var turn = 0
        val provider = object : AIProvider {
            override suspend fun generateReply(request: AIRequest): Result<AIResponse> {
                val reply = if (turn < scriptedTurns.size) {
                    scriptedTurns[turn].first
                } else {
                    "<zenith_reply>Completed: ${trace.steps.joinToString(" -> ") { it.objective }}.</zenith_reply>"
                }
                turn++
                return Result.success(AIResponse(text = reply, modelUsed = "test-planner"))
            }
            override suspend fun testConnection(settings: AppSettings) = Result.success("OK")
        }

        val repo = ChatRepository(provider, convDao, manager, injectMemoryIntoPrompt = false, brainCore = brain)
        val outcome = repo.sendMessage(taskPrompt, AppSettings()).getOrThrow()
        trace.finalUserOutput = outcome.aiMessage.content
        trace.finalStatus = if (trace.steps.isNotEmpty() && !trace.finalUserOutput.contains("Status: Incomplete")) {
            AgentTaskState.COMPLETED
        } else {
            AgentTaskState.FAILED
        }
        return trace
    }

    @Test
    fun testA_through_E_autonomousExecutionAndCleanReporting() = runTest {
        // TEST A: Open WhatsApp -> Settings -> Storage and data -> return without changing anything
        val testA = runSimulatedAgentTask(
            taskPrompt = "Open WhatsApp -> open Settings -> open Storage and data -> return without changing anything.",
            initialScreen = "ZENITH Home",
            scriptedTurns = listOf(
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"open_app","target":"WhatsApp"}}</zenith_tool_call>""" to
                    "Opened WhatsApp.\nApp: WhatsApp (com.whatsapp)\nScreen: WhatsApp > Chats\nKey Targets: [2] More options(3-dot)\n[RAW_UI_TREE]\nACTIVE APP: com.whatsapp\nTOP: [1]Camera<TAP> | [2]More options(3-dot)<3-DOT>",
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"tap_text","target":"More options"}}</zenith_tool_call>""" to
                    "Tapped \"More options\".\nApp: WhatsApp (com.whatsapp)\nScreen: WhatsApp > Overflow Menu\nKey Targets: [5] Settings\n[RAW_UI_TREE]\nACTIVE APP: com.whatsapp\nMAIN: [5]Settings<TAP>",
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"tap_text","target":"Settings"}}</zenith_tool_call>""" to
                    "Tapped \"Settings\".\nApp: WhatsApp (com.whatsapp)\nScreen: WhatsApp > Settings\nKey Targets: [4] Storage and data\n[RAW_UI_TREE]\nACTIVE APP: com.whatsapp\nMAIN: [4]Storage and data<TAP>",
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"tap_text","target":"Storage and data"}}</zenith_tool_call>""" to
                    "Tapped \"Storage and data\".\nApp: WhatsApp (com.whatsapp)\nScreen: WhatsApp > Storage and data\nKey Targets: [1] Manage storage\n[RAW_UI_TREE]\nACTIVE APP: com.whatsapp\nMAIN: [1]Manage storage<TAP>",
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"return_to_zenith"}}</zenith_tool_call>""" to
                    "Returned to ZENITH chat."
            )
        )
        assertEquals(5, testA.steps.size)
        assertEquals(AgentTaskState.COMPLETED, testA.finalStatus)
        assertFalse(testA.finalUserOutput.contains("ACTIVE APP:"))
        assertFalse(testA.finalUserOutput.contains("[Completed: android_agent]"))

        // TEST B: Android Settings -> Display -> inspect brightness -> return
        val testB = runSimulatedAgentTask(
            taskPrompt = "Open Android Settings -> Display -> inspect brightness -> return.",
            initialScreen = "ZENITH Home",
            scriptedTurns = listOf(
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"open_settings","target":"display"}}</zenith_tool_call>""" to
                    "Opened Display settings.\nApp: Android Settings\nScreen: Android Settings > Display\nKey Targets: [2] Brightness level\n[RAW_UI_TREE]\nACTIVE APP: com.android.settings\nMAIN: [2]Brightness level 62%<TAP>",
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"return_to_zenith"}}</zenith_tool_call>""" to
                    "Returned to ZENITH chat."
            )
        )
        assertEquals(2, testB.steps.size)
        assertEquals(AgentTaskState.COMPLETED, testB.finalStatus)

        // TEST C: Gallery -> identify latest photo -> return
        val testC = runSimulatedAgentTask(
            taskPrompt = "Open Gallery -> identify the latest photo -> describe it -> return.",
            initialScreen = "ZENITH Home",
            scriptedTurns = listOf(
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"open_app","target":"Gallery"}}</zenith_tool_call>""" to
                    "Opened Gallery.\nApp: Gallery\nScreen: Gallery\nKey Targets: [1] Photo taken today\n[RAW_UI_TREE]\nACTIVE APP: com.sec.android.gallery3d\nMAIN: [1]Photo taken today<TAP>",
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"return_to_zenith"}}</zenith_tool_call>""" to
                    "Returned to ZENITH chat."
            )
        )
        assertEquals(2, testC.steps.size)
        assertEquals(AgentTaskState.COMPLETED, testC.finalStatus)

        // TEST D: Contacts -> find an existing contact -> inspect -> return
        val testD = runSimulatedAgentTask(
            taskPrompt = "Open Contacts -> find an existing contact -> inspect its information -> return.",
            initialScreen = "ZENITH Home",
            scriptedTurns = listOf(
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"open_app","target":"Contacts"}}</zenith_tool_call>""" to
                    "Opened Contacts.\nApp: Contacts\nScreen: Contacts\nKey Targets: [2] Ali Khan\n[RAW_UI_TREE]\nACTIVE APP: com.android.contacts\nMAIN: [2]Ali Khan<TAP>",
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"tap_text","target":"Ali Khan"}}</zenith_tool_call>""" to
                    "Tapped \"Ali Khan\".\nApp: Contacts\nScreen: Contacts\nKey Targets: [1] +92 300 1234567\n[RAW_UI_TREE]\nACTIVE APP: com.android.contacts\nMAIN: [1]+92 300 1234567<TXT>",
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"return_to_zenith"}}</zenith_tool_call>""" to
                    "Returned to ZENITH chat."
            )
        )
        assertEquals(3, testD.steps.size)
        assertEquals(AgentTaskState.COMPLETED, testD.finalStatus)

        // TEST E: Android Settings -> Battery -> inspect -> return
        val testE = runSimulatedAgentTask(
            taskPrompt = "Open Android Settings -> Battery -> inspect information -> return.",
            initialScreen = "ZENITH Home",
            scriptedTurns = listOf(
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"open_settings","target":"battery"}}</zenith_tool_call>""" to
                    "Opened Battery settings.\nApp: Android Settings\nScreen: Android Settings > Battery\nKey Targets: [1] 84% remaining\n[RAW_UI_TREE]\nACTIVE APP: com.android.settings\nMAIN: [1]84% remaining<TXT>",
                """<zenith_tool_call>{"tool":"android_agent","args":{"action":"return_to_zenith"}}</zenith_tool_call>""" to
                    "Returned to ZENITH chat."
            )
        )
        assertEquals(2, testE.steps.size)
        assertEquals(AgentTaskState.COMPLETED, testE.finalStatus)
    }

    @Test
    fun observeOnlyNeverClaimsCompletionAndNeverLeaksRawDump() = runTest {
        val memDao = InMemoryDao()
        val convDao = InMemoryConvDao()
        val manager = MemoryManager(memDao)
        val registry = ZenithToolRegistry()
        registry.register(
            RegisteredTool(
                name = "android_agent",
                purpose = "Observe screen",
                inputSchema = "{}",
                handler = { _, _ ->
                    ToolExecutionResult(
                        toolName = "android_agent",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "SCREEN OBSERVATION (Task still in progress):\nApp: WhatsApp\nScreen: WhatsApp > Chats\n[RAW_UI_TREE]\nACTIVE APP: com.whatsapp\nTOP: [1]Camera<TAP> | [2]More options(3-dot)<3-DOT>"
                    )
                }
            )
        )
        val brain = ZenithBrainCore(manager, toolRegistry = registry)
        var calls = 0
        val provider = object : AIProvider {
            override suspend fun generateReply(request: AIRequest): Result<AIResponse> {
                calls++
                return if (calls == 1) {
                    Result.success(AIResponse(text = """<zenith_tool_call>{"tool":"android_agent","args":{"action":"observe"}}</zenith_tool_call>""", modelUsed = "test"))
                } else {
                    Result.success(AIResponse(text = "", modelUsed = "test"))
                }
            }
            override suspend fun testConnection(settings: AppSettings) = Result.success("OK")
        }

        val repo = ChatRepository(provider, convDao, manager, injectMemoryIntoPrompt = false, brainCore = brain)
        val outcome = repo.sendMessage("Open WhatsApp Settings", AppSettings()).getOrThrow()
        val text = outcome.aiMessage.content

        assertFalse("Must never leak raw [Completed: android_agent] dump", text.contains("[Completed: android_agent]"))
        assertFalse("Must never leak raw ACTIVE APP dump", text.contains("ACTIVE APP:"))
        assertFalse("Must never leak raw node list", text.contains("[2]More options(3-dot)<3-DOT>"))
        assertTrue("Must honestly report incomplete status", text.contains("Incomplete") || text.contains("not executed"))
    }

    @Test
    fun safetyGateAndSemanticInterpreterBehaveAccurately() {
        assertEquals(SafetyVerdict.ALLOW, AutomationSafetyGate.assessAction("tap_text", "More options").verdict)
        assertEquals(SafetyVerdict.ALLOW, AutomationSafetyGate.assessAction("tap_text", "Storage and data").verdict)
        assertEquals(SafetyVerdict.REQUIRE_CONFIRMATION, AutomationSafetyGate.assessAction("tap_text", "Send").verdict)
        assertEquals(SafetyVerdict.REQUIRE_CONFIRMATION, AutomationSafetyGate.assessAction("tap_text", "Factory reset").verdict)
        assertEquals(SafetyVerdict.BLOCK, AutomationSafetyGate.assessPackage("com.hblmobile.banking").verdict)

        val semantic = SemanticScreenInterpreter.buildSemanticHeader(
            "com.whatsapp",
            "ACTIVE APP: com.whatsapp\nTOP: [1]Camera<TAP> | [2]More options(3-dot)<3-DOT>\nMAIN: [3]Chats<TXT>"
        )
        assertTrue(semantic.contains("App: WhatsApp"))
        assertTrue(semantic.contains("Screen: WhatsApp > Chats"))
        assertTrue(semantic.contains("[2] More options(3-dot)"))
    }
}
