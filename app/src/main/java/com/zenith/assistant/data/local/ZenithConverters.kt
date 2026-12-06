package com.zenith.assistant.data.local

import androidx.room.TypeConverter
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MessageSender

class ZenithConverters {
    @TypeConverter
    fun fromMemoryCategory(value: MemoryCategory): String = value.name

    @TypeConverter
    fun toMemoryCategory(value: String): MemoryCategory =
        runCatching { MemoryCategory.valueOf(value) }.getOrDefault(MemoryCategory.IMPORTANT_FACT)

    @TypeConverter
    fun fromMessageSender(value: MessageSender): String = value.name

    @TypeConverter
    fun toMessageSender(value: String): MessageSender =
        runCatching { MessageSender.valueOf(value) }.getOrDefault(MessageSender.AI)
}
