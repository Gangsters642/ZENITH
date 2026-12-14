package com.zenith.assistant

import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.AIResponse
import com.zenith.assistant.ai.AIToolCall
import com.zenith.assistant.ai.adapters.OpenAICompatibleAdapter
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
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

class Phase3_1ToolAndMemoryTest {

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

    @Test
    fun allMemoryToolsAreDiscoverableAndExecuteRealDatabaseOperations() = runTest {
        val dao = InMemoryDao()
        val manager = MemoryManager(dao)
        val registry = ZenithToolRegistry()
        ZenithAppToolsRegistrar.registerAll(registry = registry, memoryManager = manager)

        val expected = listOf(
            "save_memory", "search_memory", "update_memory",
            "delete_memory", "delete_all_memories", "list_memories", "get_memory_details"
        )
        expected.forEach { name ->
            val tool = registry.getTool(name)
            assertTrue("Missing tool $name", tool != null && tool.inputSchema.isNotBlank())
        }

        val ctx = ToolExecutionContext("conv-1")
        // Save 2 memories
        val save1 = registry.execute(
            "save_memory",
            JSONObject("""{"content":"Owner project is The Boys Retail","category":"PROJECTS_GOALS","importance":5}"""),
            ctx
        )
        assertEquals(ToolExecutionStatus.COMPLETED, save1.status)
        val id1 = JSONObject(save1.dataJson).getString("id")

        registry.execute(
            "save_memory",
            JSONObject("""{"content":"Owner prefers Roman Urdu","category":"PREFERENCE","importance":4}"""),
            ctx
        )
        assertEquals(2, dao.getAllMemories().size)

        // Update first memory
        val upd = registry.execute(
            "update_memory",
            JSONObject("""{"id":"$id1","content":"Owner project is The Boys Retail clothing store"}"""),
            ctx
        )
        assertEquals(ToolExecutionStatus.COMPLETED, upd.status)
        assertTrue(dao.getMemoryById(id1)!!.content.contains("clothing store"))

        // Delete single memory
        val delOne = registry.execute("delete_memory", JSONObject("""{"id":"$id1"}"""), ctx)
        assertEquals(ToolExecutionStatus.COMPLETED, delOne.status)
        assertEquals(1, dao.getAllMemories().size)

        // Delete all memories and verify DB == 0
        val delAll = registry.execute("delete_all_memories", JSONObject(), ctx)
        assertEquals(ToolExecutionStatus.COMPLETED, delAll.status)
        assertEquals(0, JSONObject(delAll.dataJson).getInt("remainingCount"))
        assertTrue(dao.getAllMemories().isEmpty())
    }

    @Test
    fun brainToolLoopDeletesAllMemoriesFromDatabaseBeforeConfirming() = runTest {
        val memDao = InMemoryDao()
        val convDao = InMemoryConvDao()
        val manager = MemoryManager(memDao)
        manager.saveMemory("Project: The Boys Retail", MemoryCategory.PROJECTS_GOALS, importance = 5)
        manager.saveMemory("Prefers Roman Urdu", MemoryCategory.PREFERENCE, importance = 4)
        assertEquals(2, memDao.getAllMemories().size)

        val registry = ZenithToolRegistry()
        ZenithAppToolsRegistrar.registerAll(registry = registry, memoryManager = manager, conversationDao = convDao)
        val brain = ZenithBrainCore(manager, toolRegistry = registry)

        var callCount = 0
        val fakeBrainProvider = object : AIProvider {
            override suspend fun generateReply(request: AIRequest): Result<AIResponse> {
                callCount++
                val last = request.conversation.last().content
                return if (callCount == 1) {
                    assertTrue(request.preparedSystemPrompt.orEmpty().contains("delete_all_memories"))
                    Result.success(AIResponse(text = """<zenith_tool_call>{"tool":"delete_all_memories","args":{}}</zenith_tool_call>""", modelUsed = "real-model"))
                } else {
                    assertTrue("Follow-up must contain verified tool result", last.contains("[ZENITH_TOOL_RESULTS]"))
                    assertTrue(last.contains("COMPLETED"))
                    Result.success(AIResponse(text = "<zenith_reply>Verified: All 2 memories have been permanently erased from your Memory Vault.</zenith_reply>", modelUsed = "real-model"))
                }
            }
            override suspend fun testConnection(settings: AppSettings) = Result.success("OK")
        }

        val repo = ChatRepository(fakeBrainProvider, convDao, manager, injectMemoryIntoPrompt = true, brainCore = brain)
        val outcome = repo.sendMessage("Delete all memories", AppSettings()).getOrThrow()

        assertEquals(2, callCount)
        assertTrue("Database must actually be empty after delete_all_memories", memDao.getAllMemories().isEmpty())
        assertFalse(outcome.aiMessage.content.contains("<zenith_tool_call>"))
        assertTrue(outcome.aiMessage.content.contains("erased", ignoreCase = true))
    }

    @Test
    fun failedToolReportsHonestFailureToBrain() = runTest {
        val registry = ZenithToolRegistry()
        registry.register(
            RegisteredTool(
                name = "failing_tool",
                purpose = "Test failure reporting",
                inputSchema = "{}",
                handler = { _, _ -> throw IllegalStateException("Disk locked") }
            )
        )
        val res = registry.execute("failing_tool", JSONObject(), ToolExecutionContext())
        assertEquals(ToolExecutionStatus.FAILED, res.status)
        assertTrue(res.summary.contains("Disk locked"))

        val unknown = registry.execute("nonexistent_tool", JSONObject(), ToolExecutionContext())
        assertEquals(ToolExecutionStatus.FAILED, unknown.status)
    }

    @Test
    fun toolCallParserExtractsSingleAndArrayCallsCleanly() {
        val parsed = BrainToolCallParser.parse(
            """<zenith_tool_call>{"tool":"search_memory","args":{"query":"Retail"}}</zenith_tool_call>"""
        )
        assertEquals(1, parsed.toolCalls.size)
        assertEquals("search_memory", parsed.toolCalls.first().toolName)
        assertEquals("Retail", parsed.toolCalls.first().args.getString("query"))
        assertEquals("", parsed.visibleTextWithoutTags)
    }

    @Test
    fun nativeOpenAiToolCallWithNullContentParsesCleanlyAndNeverShowsNull() {
        val adapter = OpenAICompatibleAdapter()
        val profile = ProviderProfile(
            displayName = "OpenAI-Compatible",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "https://example.com/v1",
            endpointPath = "/chat/completions",
            modelName = "deepseek-v4.1-flash-free"
        )
        val rawJson = """
            {
              "model": "deepseek-v4.1-flash-free",
              "choices": [
                {
                  "finish_reason": "tool_calls",
                  "message": {
                    "role": "assistant",
                    "content": null,
                    "tool_calls": [
                      {
                        "id": "call_1",
                        "type": "function",
                        "function": {
                          "name": "update_app_settings",
                          "arguments": "{\"themeStyle\":\"ELECTRIC_BLUE\"}"
                        }
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val parsed = adapter.parseChatResponse(rawJson, profile).getOrThrow()
        assertEquals("", parsed.text)
        assertEquals(1, parsed.toolCalls.size)
        assertEquals("update_app_settings", parsed.toolCalls.first().name)
        assertTrue(parsed.toolCalls.first().argumentsJson.contains("ELECTRIC_BLUE"))
    }

    @Test
    fun navigationAndChatToolsAreRegisteredAndExecutable() = runTest {
        val dao = InMemoryDao()
        val convDao = InMemoryConvDao()
        val manager = MemoryManager(dao)
        val registry = ZenithToolRegistry()
        val brain = ZenithBrainCore(manager, toolRegistry = registry)
        val fakeProvider = object : AIProvider {
            override suspend fun generateReply(request: AIRequest) = Result.success(AIResponse("OK"))
            override suspend fun testConnection(settings: AppSettings) = Result.success("OK")
        }
        val chatRepo = ChatRepository(fakeProvider, convDao, manager, brainCore = brain)

        ZenithAppToolsRegistrar.registerAll(
            registry = registry,
            memoryManager = manager,
            conversationDao = convDao,
            chatRepository = chatRepo,
            enableNavigationTool = true
        )

        val navTool = registry.getTool("navigate_to_screen")
        assertTrue(navTool != null)
        val navRes = registry.execute("navigate_to_screen", JSONObject("""{"screen":"SETTINGS"}"""), ToolExecutionContext())
        assertEquals(ToolExecutionStatus.COMPLETED, navRes.status)

        val newChatRes = registry.execute("create_new_conversation", JSONObject(), ToolExecutionContext())
        assertEquals(ToolExecutionStatus.COMPLETED, newChatRes.status)
        assertTrue(convDao.getAllConversations().isNotEmpty())

        val clearRes = registry.execute("clear_current_conversation", JSONObject(), ToolExecutionContext())
        assertEquals(ToolExecutionStatus.COMPLETED, clearRes.status)
    }
}