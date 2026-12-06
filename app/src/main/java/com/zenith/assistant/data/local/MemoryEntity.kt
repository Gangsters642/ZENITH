package com.zenith.assistant.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MemoryItem

@Entity(
    tableName = "memories",
    indices = [
        Index(value = ["category"]),
        Index(value = ["updatedAt"])
    ]
)
data class MemoryEntity(
    @PrimaryKey val id: String,
    val content: String,
    val category: MemoryCategory,
    val createdAt: Long,
    val updatedAt: Long,
    val importance: Int,
    val sourceConversationId: String?,
    val tagsCsv: String
) {
    fun toDomain(): MemoryItem = MemoryItem(
        id = id,
        content = content,
        category = category,
        createdAt = createdAt,
        updatedAt = updatedAt,
        importance = importance,
        sourceConversationId = sourceConversationId,
        tags = tagsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    )

    companion object {
        fun fromDomain(item: MemoryItem): MemoryEntity = MemoryEntity(
            id = item.id,
            content = item.content.trim(),
            category = item.category,
            createdAt = item.createdAt,
            updatedAt = item.updatedAt,
            importance = item.importance.coerceIn(1, 5),
            sourceConversationId = item.sourceConversationId,
            tagsCsv = item.tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().joinToString(",")
        )
    }
}
