package com.zenith.assistant.memory

import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.zenith.assistant.data.local.MemoryDao
import com.zenith.assistant.data.local.MemoryEntity
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MemoryItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

enum class SaveOutcome {
    CREATED,
    UPDATED_EXISTING,
    REJECTED_EMPTY,
    REJECTED_SENSITIVE
}

data class MemorySaveResult(
    val outcome: SaveOutcome,
    val memory: MemoryItem? = null,
    val message: String
)

data class ClearAllMemoriesResult(
    val success: Boolean,
    val deletedCount: Int,
    val remainingCount: Int,
    val errorMessage: String? = null
)

data class DeleteMemoryResult(
    val success: Boolean,
    val deletedMemory: MemoryItem? = null,
    val errorMessage: String? = null
)

class MemoryManager(
    private val memoryDao: MemoryDao,
    private val extractor: MemoryExtractor = MemoryExtractor(),
    private val database: RoomDatabase? = null
) {
    fun observeAllMemories(): Flow<List<MemoryItem>> =
        memoryDao.observeAllMemories()
            .map { list -> list.map { it.toDomain() } }
            .catch { emit(emptyList()) }

    fun observeMemoryCount(): Flow<Int> =
        memoryDao.observeMemoryCount().catch { emit(0) }

    suspend fun getAllMemories(): List<MemoryItem> =
        memoryDao.getAllMemories().map { it.toDomain() }

    suspend fun getMemoryById(id: String): MemoryItem? =
        memoryDao.getMemoryById(id)?.toDomain()

    suspend fun saveMemory(
        content: String,
        category: MemoryCategory,
        importance: Int = 3,
        sourceConversationId: String? = null,
        tags: List<String> = emptyList()
    ): MemorySaveResult {
        val cleaned = content.trim()
        if (cleaned.isEmpty()) {
            return MemorySaveResult(SaveOutcome.REJECTED_EMPTY, null, "Memory content cannot be empty.")
        }
        if (extractor.isSensitive(cleaned)) {
            return MemorySaveResult(
                SaveOutcome.REJECTED_SENSITIVE,
                null,
                "Blocked: sensitive credentials or payment data cannot be saved to memory."
            )
        }

        val existingAll = memoryDao.getAllMemories().map { it.toDomain() }
        val duplicate = findDuplicate(cleaned, category, existingAll)

        val now = System.currentTimeMillis()
        return if (duplicate != null) {
            val updated = duplicate.copy(
                content = cleaned,
                category = category,
                updatedAt = now,
                importance = maxOf(duplicate.importance, importance.coerceIn(1, 5)),
                tags = (duplicate.tags + tags).distinct()
            )
            memoryDao.updateMemory(MemoryEntity.fromDomain(updated))
            MemorySaveResult(SaveOutcome.UPDATED_EXISTING, updated, "Updated existing memory.")
        } else {
            val created = MemoryItem(
                content = cleaned,
                category = category,
                createdAt = now,
                updatedAt = now,
                importance = importance.coerceIn(1, 5),
                sourceConversationId = sourceConversationId,
                tags = tags
            )
            memoryDao.insertMemory(MemoryEntity.fromDomain(created))
            MemorySaveResult(SaveOutcome.CREATED, created, "Saved to local Memory Vault.")
        }
    }

    suspend fun updateMemory(memory: MemoryItem): Result<MemoryItem> {
        val cleaned = memory.content.trim()
        if (cleaned.isEmpty()) return Result.failure(IllegalArgumentException("Memory content cannot be empty."))
        if (extractor.isSensitive(cleaned)) {
            return Result.failure(SecurityException("Sensitive secrets or payment info cannot be saved."))
        }
        val updated = memory.copy(
            content = cleaned,
            updatedAt = System.currentTimeMillis(),
            importance = memory.importance.coerceIn(1, 5)
        )
        memoryDao.updateMemory(MemoryEntity.fromDomain(updated))
        return Result.success(updated)
    }

    suspend fun deleteMemory(id: String) {
        memoryDao.deleteMemoryById(id)
    }

    suspend fun deleteMemoryVerified(id: String): DeleteMemoryResult {
        return try {
            val target = memoryDao.getMemoryById(id)?.toDomain()
                ?: return DeleteMemoryResult(false, null, "Memory with ID '$id' was not found.")
            runInTransactionIfAvailable {
                memoryDao.deleteMemoryById(id)
            }
            val stillExists = memoryDao.getMemoryById(id) != null
            if (stillExists) {
                DeleteMemoryResult(false, target, "Database verification failed: memory still exists after delete.")
            } else {
                DeleteMemoryResult(true, target)
            }
        } catch (e: Exception) {
            DeleteMemoryResult(false, null, "Failed to delete memory: ${e.localizedMessage ?: "Database error"}")
        }
    }

    suspend fun clearAllMemories() {
        clearAllMemoriesVerified()
    }

    /**
     * Transaction-safe deletion of all persistent memories with direct post-delete database verification.
     * Does NOT touch chat history, API keys, or app settings.
     */
    suspend fun clearAllMemoriesVerified(): ClearAllMemoriesResult {
        return try {
            val beforeCount = memoryDao.getAllMemories().size
            runInTransactionIfAvailable {
                memoryDao.clearAllMemories()
            }
            val remaining = memoryDao.getAllMemories().size
            if (remaining == 0) {
                ClearAllMemoriesResult(
                    success = true,
                    deletedCount = beforeCount,
                    remainingCount = 0
                )
            } else {
                ClearAllMemoriesResult(
                    success = false,
                    deletedCount = (beforeCount - remaining).coerceAtLeast(0),
                    remainingCount = remaining,
                    errorMessage = "Verification failed: $remaining memory record(s) still remain in the database."
                )
            }
        } catch (e: Exception) {
            val remaining = runCatching { memoryDao.getAllMemories().size }.getOrDefault(-1)
            ClearAllMemoriesResult(
                success = false,
                deletedCount = 0,
                remainingCount = remaining,
                errorMessage = "Database error while clearing memories: ${e.localizedMessage ?: "Unknown error"}"
            )
        }
    }

    suspend fun searchMemories(query: String): List<MemoryItem> {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return memoryDao.getAllMemories().map { it.toDomain() }
        return memoryDao.searchMemories(cleaned).map { it.toDomain() }
    }

    suspend fun getOwnerProfile(): List<MemoryItem> {
        return memoryDao.getMemoriesByCategory(MemoryCategory.OWNER_PROFILE).map { it.toDomain() }
    }

    suspend fun getRecentMemories(limit: Int = 10): List<MemoryItem> {
        return memoryDao.getRecentMemories(limit).map { it.toDomain() }
    }

    suspend fun getImportantMemories(minImportance: Int = 4, limit: Int = 10): List<MemoryItem> {
        return memoryDao.getImportantMemories(minImportance, limit).map { it.toDomain() }
    }

    suspend fun forgetMatching(query: String): Int {
        val matches = searchMemories(query)
        runInTransactionIfAvailable {
            matches.forEach { memoryDao.deleteMemoryById(it.id) }
        }
        return matches.size
    }

    suspend fun retrieveRelevantContext(userMessage: String, maxItems: Int = 6): List<MemoryItem> {
        val all = memoryDao.getAllMemories().map { it.toDomain() }
        if (all.isEmpty()) return emptyList()

        val queryTokens = tokenize(userMessage)
        val asksAboutMemory = userMessage.lowercase().let {
            it.contains("remember") || it.contains("know about me") || it.contains("my profile") || it.contains("memory")
        }

        val scored = all.map { item ->
            val itemTokens = tokenize(item.content + " " + item.tags.joinToString(" "))
            val overlap = queryTokens.count { it in itemTokens }

            var score = 0
            if (item.category == MemoryCategory.OWNER_PROFILE) score += 6
            if (item.category == MemoryCategory.PREFERENCE) score += 5
            score += overlap * 8
            score += item.importance
            if (asksAboutMemory) score += 4

            item to score
        }

        return scored
            .filter { (item, score) ->
                asksAboutMemory ||
                    item.category == MemoryCategory.OWNER_PROFILE ||
                    item.category == MemoryCategory.PREFERENCE ||
                    score >= 10
            }
            .sortedWith(compareByDescending<Pair<MemoryItem, Int>> { it.second }.thenByDescending { it.first.updatedAt })
            .take(maxItems)
            .map { it.first }
    }

    private suspend fun <T> runInTransactionIfAvailable(block: suspend () -> T): T {
        val db = database
        return if (db != null) db.withTransaction { block() } else block()
    }

    private fun findDuplicate(
        newContent: String,
        category: MemoryCategory,
        existing: List<MemoryItem>
    ): MemoryItem? {
        val normalizedNew = normalize(newContent)
        val newTokens = tokenize(newContent)

        return existing.firstOrNull { item ->
            val normalizedExisting = normalize(item.content)
            if (normalizedExisting == normalizedNew) return@firstOrNull true

            if (category == MemoryCategory.OWNER_PROFILE &&
                item.category == MemoryCategory.OWNER_PROFILE &&
                normalizedNew.contains("preferred name") &&
                normalizedExisting.contains("preferred name")
            ) {
                return@firstOrNull true
            }

            if (item.category == category && newTokens.isNotEmpty()) {
                val existingTokens = tokenize(item.content)
                if (existingTokens.isNotEmpty()) {
                    val intersection = newTokens.intersect(existingTokens).size.toDouble()
                    val union = newTokens.union(existingTokens).size.toDouble()
                    if (union > 0 && (intersection / union) >= 0.72) {
                        return@firstOrNull true
                    }
                }
            }
            false
        }
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun tokenize(text: String): Set<String> =
        normalize(text).split(" ").filter { it.length >= 3 }.toSet()
}
