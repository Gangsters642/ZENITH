package com.zenith.assistant

import com.zenith.assistant.ai.MockAIProvider
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.local.ConversationDao
import com.zenith.assistant.data.local.ConversationEntity
import com.zenith.assistant.data.local.MemoryDao
import com.zenith.assistant.data.local.MemoryEntity
import com.zenith.assistant.data.local.MessageEntity
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.memory.SaveOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2MemoryAndChatTest {

    private class InMemoryMemoryDao : MemoryDao {
        private val store = MutableStateFlow<List<MemoryEntity>>(emptyList())

        override fun observeAllMemories(): Flow<List<MemoryEntity>> = store
        override fun observeMemoryCount(): Flow<Int> = store.map { it.size }
        override suspend fun getAllMemories(): List<MemoryEntity> = store.value
        override suspend fun getMemoryById(id: String): MemoryEntity? = store.value.firstOrNull { it.id == id }
        override suspend fun getMemoriesByCategory(category: MemoryCategory): List<MemoryEntity> =
            store.value.filter { it.category == category }
        override suspend fun getRecentMemories(limit: Int): List<MemoryEntity> =
            store.value.sortedByDescending { it.updatedAt }.take(limit)
        override suspend fun getImportantMemories(minImportance: Int, limit: Int): List<MemoryEntity> =
            store.value.filter { it.importance >= minImportance }.take(limit)
        override suspend fun searchMemories(query: String): List<MemoryEntity> =
            store.value.filter {
                it.content.contains(query, ignoreCase = true) || it.tagsCsv.contains(query, ignoreCase = true)
            }
        override suspend fun insertMemory(memory: MemoryEntity) {
            store.value = store.value.filterNot { it.id == memory.id } + memory
        }
        override suspend fun updateMemory(memory: MemoryEntity) = insertMemory(memory)
        override suspend fun deleteMemoryById(id: String) {
            store.value = store.value.filterNot { it.id == id }
        }
        override suspend fun clearAllMemories() {
            store.value = emptyList()
        }
    }

    private class InMemoryConversationDao : ConversationDao {
        private val conversations = MutableStateFlow<List<ConversationEntity>>(emptyList())
        private val messages = MutableStateFlow<List<MessageEntity>>(emptyList())

        override fun observeConversations(): Flow<List<ConversationEntity>> = conversations
        override suspend fun getAllConversations(): List<ConversationEntity> =
            conversations.value.sortedByDescending { it.updatedAt }
        override suspend fun getConversationById(conversationId: String): ConversationEntity? =
            conversations.value.firstOrNull { it.id == conversationId }
        override suspend fun upsertConversation(conversation: ConversationEntity) {
            conversations.value = conversations.value.filterNot { it.id == conversation.id } + conversation
        }
        override suspend fun updateConversationTitle(conversationId: String, title: String, updatedAt: Long) {
            conversations.value = conversations.value.map {
                if (it.id == conversationId) it.copy(title = title, updatedAt = updatedAt) else it
            }
        }
        override suspend fun touchConversation(conversationId: String, updatedAt: Long) {
            conversations.value = conversations.value.map {
                if (it.id == conversationId) it.copy(updatedAt = updatedAt) else it
            }
        }
        override suspend fun deleteConversation(conversationId: String) {
            conversations.value = conversations.value.filterNot { it.id == conversationId }
            messages.value = messages.value.filterNot { it.conversationId == conversationId }
        }
        override fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
            messages.map { list -> list.filter { it.conversationId == conversationId }.sortedBy { it.createdAt } }
        override suspend fun getMessages(conversationId: String): List<MessageEntity> =
            messages.value.filter { it.conversationId == conversationId }.sortedBy { it.createdAt }
        override suspend fun insertMessage(message: MessageEntity) {
            messages.value = messages.value.filterNot { it.id == message.id } + message
        }
        override suspend fun clearMessages(conversationId: String) {
            messages.value = messages.value.filterNot { it.conversationId == conversationId }
        }
    }

    @Test
    fun saveRetrieveUpdateDeleteMemory() = runTest {
        val dao = InMemoryMemoryDao()
        val manager = MemoryManager(dao)

        val saveRes = manager.saveMemory("Owner builds Android apps", MemoryCategory.PROJECTS_GOALS, importance = 4)
        assertEquals(SaveOutcome.CREATED, saveRes.outcome)
        val saved = saveRes.memory!!

        val found = manager.searchMemories("Android")
        assertEquals(1, found.size)

        val updated = manager.updateMemory(saved.copy(content = "Owner builds ZENITH Android assistant")).getOrThrow()
        assertEquals("Owner builds ZENITH Android assistant", manager.searchMemories("ZENITH").first().content)

        manager.deleteMemory(updated.id)
        assertTrue(manager.searchMemories("ZENITH").isEmpty())
    }

    @Test
    fun duplicateDetectionUpdatesInsteadOfDuplicating() = runTest {
        val dao = InMemoryMemoryDao()
        val manager = MemoryManager(dao)

        val first = manager.saveMemory("Owner prefers Hinglish responses.", MemoryCategory.PREFERENCE, importance = 3)
        val second = manager.saveMemory("Owner prefers Hinglish responses.", MemoryCategory.PREFERENCE, importance = 5)

        assertEquals(SaveOutcome.CREATED, first.outcome)
        assertEquals(SaveOutcome.UPDATED_EXISTING, second.outcome)
        assertEquals(1, dao.getAllMemories().size)
        assertEquals(5, dao.getAllMemories().first().importance)
    }

    @Test
    fun sensitiveSecretsAreBlockedFromMemory() = runTest {
        val dao = InMemoryMemoryDao()
        val manager = MemoryManager(dao)

        val res = manager.saveMemory("My API key is sk-1234567890abcdef", MemoryCategory.IMPORTANT_FACT)
        assertEquals(SaveOutcome.REJECTED_SENSITIVE, res.outcome)
        assertTrue(dao.getAllMemories().isEmpty())
    }

    @Test
    fun memoryPersistsAcrossManagerReinstantiation() = runTest {
        val sharedDao = InMemoryMemoryDao()
        val firstSessionManager = MemoryManager(sharedDao)
        firstSessionManager.saveMemory("Owner's preferred name is Naeem.", MemoryCategory.OWNER_PROFILE, importance = 5)

        val restartedSessionManager = MemoryManager(sharedDao)
        val profile = restartedSessionManager.getOwnerProfile()
        assertEquals(1, profile.size)
        assertTrue(profile.first().content.contains("Naeem"))
    }

    @Test
    fun conversationPersistenceAndDeletion() = runTest {
        val memDao = InMemoryMemoryDao()
        val convDao = InMemoryConversationDao()
        val manager = MemoryManager(memDao)
        val repo = ChatRepository(MockAIProvider(simulatedDelayMs = 0), convDao, manager)

        val convId = repo.ensureActiveConversation()
        repo.sendMessage("Hello Zenith", AppSettings()).getOrThrow()

        // Simulate app restart with a fresh ChatRepository reading the same DAO
        val restartedRepo = ChatRepository(MockAIProvider(simulatedDelayMs = 0), convDao, manager)
        val restoredId = restartedRepo.ensureActiveConversation()
        assertEquals(convId, restoredId)
        val restoredMessages = restartedRepo.messages.first()
        assertTrue(restoredMessages.any { it.content == "Hello Zenith" })

        restartedRepo.deleteConversation(convId)
        assertEquals(1, convDao.getAllConversations().size)
    }

    @Test
    fun memoryExtractionAndRetrievalInfluenceChatReply() = runTest {
        val memDao = InMemoryMemoryDao()
        val convDao = InMemoryConversationDao()
        val manager = MemoryManager(memDao)
        val repo = ChatRepository(MockAIProvider(simulatedDelayMs = 0), convDao, manager)

        // Works even when memory DB starts completely empty
        assertTrue(memDao.getAllMemories().isEmpty())

        val firstOutcome = repo.sendMessage("My preferred language is Hinglish.", AppSettings()).getOrThrow()
        assertNotNull(firstOutcome.autoSavedMemoryId)

        val secondOutcome = repo.sendMessage("Explain Android Accessibility", AppSettings()).getOrThrow()
        assertTrue(
            "Expected Hinglish-influenced reply, got: ${secondOutcome.aiMessage.content}",
            secondOutcome.aiMessage.content.contains("Hinglish", ignoreCase = true) ||
                secondOutcome.aiMessage.content.contains("samajh gaya", ignoreCase = true)
        )
    }
}
