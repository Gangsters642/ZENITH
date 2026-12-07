package com.zenith.assistant.data

import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.brain.ZenithBrainCore
import com.zenith.assistant.brain.tools.ToolExecutionStatus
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

        val effectiveSettings = if (injectMemoryIntoPrompt) settings else settings.copy(memoryEnabled = false)
        val preparedBrain = brainCore.prepareContext(cleaned, effectiveSettings)
        val workingConversation = conversationDao.getMessages(convId).map { it.toDomain() }.toMutableList()

        val firstRequest = AIRequest(
            conversation = workingConversation,
            settings = effectiveSettings,
            memoryContext = preparedBrain.retrievedMemories,
            preparedSystemPrompt = preparedBrain.systemPrompt
        )

        val firstResult = try {
            aiProvider.generateReply(firstRequest)
        } catch (ce: CancellationException) {
            throw ce
        }

        val initialResponse = firstResult.getOrElse { error ->
            return persistAndFail(convId, error)
        }

        var finalRawText = initialResponse.text
        val isMock = initialResponse.modelUsed == "mock-offline"
        val fallbackNotice = initialResponse.fallbackReason
        val toolNotices = mutableListOf<String>()

        // Real Brain Tool Execution Loop (up to 2 verified tool rounds)
        var round = 0
        while (!isMock && round < 2) {
            val toolCalls = brainCore.extractToolCalls(finalRawText)
            if (toolCalls.isEmpty()) break

            val executionResults = brainCore.executeToolCalls(toolCalls, convId)
            executionResults.forEach { r ->
                val tag = if (r.status == ToolExecutionStatus.COMPLETED) "Tool OK" else "Tool Failed"
                toolNotices.add("[$tag: ${r.toolName}] ${r.summary}")
            }

            // Append transient tool call + verified results for follow-up Brain turn
            workingConversation.add(ChatMessage(conversationId = convId, content = finalRawText, sender = MessageSender.AI))
            workingConversation.add(
                ChatMessage(
                    conversationId = convId,
                    content = brainCore.formatToolResultsForBrain(executionResults),
                    sender = MessageSender.USER
                )
            )

            // Re-prepare context so freshly deleted/saved memories are reflected immediately
            val refreshedBrain = brainCore.prepareContext(cleaned, effectiveSettings)
            val followUpRequest = AIRequest(
                conversation = workingConversation,
                settings = effectiveSettings,
                memoryContext = refreshedBrain.retrievedMemories,
                preparedSystemPrompt = refreshedBrain.systemPrompt
            )

            val followUp = try {
                aiProvider.generateReply(followUpRequest)
            } catch (ce: CancellationException) {
                throw ce
            }

            finalRawText = followUp.fold(
                onSuccess = { it.text },
                onFailure = { brainCore.buildFallbackVerifiedSummary(executionResults) }
            )
            round++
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
