package com.zenith.assistant

import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.AIResponse
import com.zenith.assistant.ai.ConversationContextBuilder
import com.zenith.assistant.brain.BrainMemoryAction
import com.zenith.assistant.brain.BrainMemoryActionParser
import com.zenith.assistant.brain.ZenithBrainCore
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.local.ConversationDao
import com.zenith.assistant.data.local.ConversationEntity
import com.zenith.assistant.data.local.MemoryDao
import com.zenith.assistant.data.local.MemoryEntity
import com.zenith.assistant.data.local.MessageEntity
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.BrainLanguage
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.domain.model.ResponseStyle
import com.zenith.assistant.memory.MemoryManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3BrainCoreTest {

    private class FakeMemoryDao : MemoryDao {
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

    private class FakeConvDao : ConversationDao {
        private val convs = MutableStateFlow<List<ConversationEntity>>(emptyList())
        private val msgs = MutableStateFlow<List<MessageEntity>>(emptyList())
        override fun observeConversations(): Flow<List<ConversationEntity>> = convs
        override suspend fun getAllConversations(): List<ConversationEntity> = convs.value
        override suspend fun getConversationById(conversationId: String): ConversationEntity? =
            convs.value.firstOrNull { it.id == conversationId }
        override suspend fun upsertConversation(conversation: ConversationEntity) {
            convs.value = convs.value.filterNot { it.id == conversation.id } + conversation
        }
        override suspend fun updateConversationTitle(conversationId: String, title: String, updatedAt: Long) {
            convs.value = convs.value.map { if (it.id == conversationId) it.copy(title = title) else it }
        }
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
    fun parserStripsHiddenMemoryTagAndExtractsSaveAndForgetActions() {
        val raw = """
            Bilkul! Yaad rakh liya ke tumhein Roman Urdu pasand hai.
            <zenith_memory>{"actions":[{"op":"save","category":"PREFERENCE","content":"Owner prefers Roman Urdu responses.","importance":4,"tags":["roman-urdu","language"]},{"op":"forget","query":"old preference"}]}</zenith_memory>
        """.trimIndent()

        val parsed = BrainMemoryActionParser.parse(raw)
        assertEquals("Bilkul! Yaad rakh liya ke tumhein Roman Urdu pasand hai.", parsed.visibleText)
        assertFalse(parsed.visibleText.contains("zenith_memory"))
        assertEquals(2, parsed.actions.size)
        assertTrue(parsed.actions[0] is BrainMemoryAction.Save)
        assertTrue(parsed.actions[1] is BrainMemoryAction.Forget)
    }

    @Test
    fun contextBuilderRespectsLimitAndFiltersOldMockMessages() {
        val builder = ConversationContextBuilder()
        val history = listOf(
            ChatMessage(content = "Old question", sender = MessageSender.USER),
            ChatMessage(content = "[Mock Mode - Offline Fallback] Received your message.", sender = MessageSender.AI),
            ChatMessage(content = "Hey again! Still here — same canned mode as before.", sender = MessageSender.AI),
            ChatMessage(content = "Real question 1", sender = MessageSender.USER),
            ChatMessage(content = "Real answer 1", sender = MessageSender.AI),
            ChatMessage(content = "Real question 2", sender = MessageSender.USER)
        )
        val req = AIRequest(
            conversation = history,
            settings = AppSettings(contextMessageLimit = 4),
            preparedSystemPrompt = "SYSTEM_ZENITH"
        )
        val built = builder.buildMessages(req)
        assertEquals("SYSTEM_ZENITH", built.first().content)
        assertFalse(built.any { it.content.contains("Mock Mode") || it.content.contains("canned mode") })
        assertEquals("Real question 2", built.last().content)
    }

    @Test
    fun brainCoreIntegratesOwnerContextMemoryExtractionAndForgettingEndToEnd() = runTest {
        val memDao = FakeMemoryDao()
        val convDao = FakeConvDao()
        val manager = MemoryManager(memDao)
        val brain = ZenithBrainCore(manager)

        var capturedSystemPrompt = ""
        val fakeRealProvider = object : AIProvider {
            override suspend fun generateReply(request: AIRequest): Result<AIResponse> {
                capturedSystemPrompt = request.preparedSystemPrompt.orEmpty()
                val latestUser = request.conversation.last().content
                val reply = when {
                    latestUser.contains("Forget", ignoreCase = true) ->
                        "Okay, maine wo preference delete kar di hai.\n<zenith_memory>{\"actions\":[{\"op\":\"forget\",\"query\":\"Roman Urdu\"}]}</zenith_memory>"
                    latestUser.contains("Roman Urdu", ignoreCase = true) ->
                        "Done! Main ab Roman Urdu mein baat karunga.\n<zenith_memory>{\"actions\":[{\"op\":\"save\",\"category\":\"PREFERENCE\",\"content\":\"Owner prefers Roman Urdu.\",\"importance\":4,\"tags\":[\"roman-urdu\"]}]}</zenith_memory>"
                    else -> "Salam! Kaise help karoon?"
                }
                return Result.success(AIResponse(text = reply, modelUsed = "deepseek-real"))
            }
            override suspend fun testConnection(settings: AppSettings) = Result.success("OK")
        }

        val repo = ChatRepository(
            aiProvider = fakeRealProvider,
            conversationDao = convDao,
            memoryManager = manager,
            injectMemoryIntoPrompt = true,
            brainCore = brain
        )

        val settings = AppSettings(
            preferredLanguage = BrainLanguage.ROMAN_URDU,
            responseStyle = ResponseStyle.CONCISE,
            memoryEnabled = true
        )

        // 1. Natural-language save in Roman Urdu
        val turn1 = repo.sendMessage("Yaad rakhna ke mujhe Roman Urdu pasand hai.", settings).getOrThrow()
        assertFalse(turn1.aiMessage.content.contains("<zenith_memory>"))
        assertEquals(1, memDao.getAllMemories().size)

        // 2. Next turn receives Owner Context + saved preference in system prompt
        repo.sendMessage("Salam Zenith", settings).getOrThrow()
        assertTrue(capturedSystemPrompt.contains("ZENITH"))
        assertTrue(capturedSystemPrompt.contains("Roman Urdu"))

        // 3. Natural-language forget actually removes from DB
        repo.sendMessage("Forget my Roman Urdu preference", settings).getOrThrow()
        assertTrue(memDao.getAllMemories().isEmpty())
    }

    @Test
    fun disabledMemorySkipsRetrievalAndExtraction() = runTest {
        val memDao = FakeMemoryDao()
        val manager = MemoryManager(memDao)
        manager.saveMemory("Owner builds ZENITH", MemoryCategory.PROJECTS_GOALS, importance = 5)
        val brain = ZenithBrainCore(manager)

        val settingsOff = AppSettings(memoryEnabled = false)
        val ctx = brain.prepareContext("Tell me about my project", settingsOff)
        assertTrue(ctx.retrievedMemories.isEmpty())
        assertFalse(ctx.systemPrompt.contains("Owner builds ZENITH"))
        assertFalse(ctx.systemPrompt.contains("<zenith_memory>"))
    }
}
