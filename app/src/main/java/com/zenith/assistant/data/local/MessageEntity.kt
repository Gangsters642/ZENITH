package com.zenith.assistant.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MessageSender

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["conversationId"])]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val content: String,
    val sender: MessageSender,
    val timestamp: String,
    val createdAt: Long,
    val isError: Boolean
) {
    fun toDomain(): ChatMessage = ChatMessage(
        id = id,
        conversationId = conversationId,
        content = content,
        sender = sender,
        timestamp = timestamp,
        createdAt = createdAt,
        isError = isError
    )

    companion object {
        fun fromDomain(message: ChatMessage): MessageEntity = MessageEntity(
            id = message.id,
            conversationId = message.conversationId,
            content = message.content,
            sender = message.sender,
            timestamp = message.timestamp,
            createdAt = message.createdAt,
            isError = message.isError
        )
    }
}
