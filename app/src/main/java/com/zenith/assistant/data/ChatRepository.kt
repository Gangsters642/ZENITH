package com.zenith.assistant.data

import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.data.local.ConversationDao
import com.zenith.assistant.data.local.ConversationEntity
import com.zenith.assistant.data.local.MessageEntity
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.Conversation
import com.zenith.assistant.domain.model.MemoryItem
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
    private val injectMemoryIntoPrompt: Boolean = false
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

    suspend fun sendMessage(text: String, settings: AppSettings): Result<SendMessageOutcome> {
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

        var memoryNotice: String? = null
        var autoSavedId: String? = null
        when (val extracted = memoryExtractor.analyzeUserMessage(cleaned)) {
            is ExtractionResult.BlockedSensitive -> memoryNotice = extracted.reason
            is ExtractionResult.ForgetRequest -> {
                val removed = memoryManager.forgetMatching(extracted.targetQuery)
                memoryNotice = if (removed > 0) "Forgot $removed matching memory item(s)."
                else "No matching memory found for \"${extracted.targetQuery}\"."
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
                    memoryNotice = "Memory saved (${extracted.category.displayName}): ${extracted.content}"
                    autoSavedId = saveRes.memory?.id
                }
            }
            ExtractionResult.None -> Unit
        }

        val relevantMemories: List<MemoryItem> = if (injectMemoryIntoPrompt) {
            memoryManager.retrieveRelevantContext(cleaned, maxItems = 6)
        } else {
            emptyList()
        }

        val fullHistory = conversationDao.getMessages(convId).map { it.toDomain() }
        val aiRequest = AIRequest(
            conversation = fullHistory,
            settings = settings,
            memoryContext = relevantMemories
        )

        val result = try {
            aiProvider.generateReply(aiRequest)
        } catch (ce: CancellationException) {
            throw ce
        }

        return result.fold(
            onSuccess = { aiResponse ->
                val aiMessage = ChatMessage(
                    conversationId = convId,
                    content = aiResponse.text,
                    sender = MessageSender.AI,
                    createdAt = System.currentTimeMillis()
                )
                conversationDao.insertMessage(MessageEntity.fromDomain(aiMessage))
                conversationDao.touchConversation(convId, aiMessage.createdAt)
                Result.success(
                    SendMessageOutcome(
                        aiMessage = aiMessage,
                        memoryNotice = memoryNotice,
                        autoSavedMemoryId = autoSavedId,
                        fallbackNotice = aiResponse.fallbackReason
                    )
                )
            },
            onFailure = { error ->
                val errorText = error.localizedMessage ?: "Unable to reach AI provider."
                val errorMsg = ChatMessage(
                    conversationId = convId,
                    content = errorText,
                    sender = MessageSender.AI,
                    createdAt = System.currentTimeMillis(),
                    isError = true
                )
                conversationDao.insertMessage(MessageEntity.fromDomain(errorMsg))
                Result.failure(error)
            }
        )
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
