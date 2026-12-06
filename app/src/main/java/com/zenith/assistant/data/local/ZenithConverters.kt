package com.zenith.assistant.data.local

import androidx.room.TypeConverter
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.domain.model.ProviderType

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

    @TypeConverter
    fun fromProviderType(value: ProviderType): String = value.name

    @TypeConverter
    fun toProviderType(value: String): ProviderType =
        runCatching { ProviderType.valueOf(value) }.getOrDefault(ProviderType.OPENAI_COMPATIBLE)

    @TypeConverter
    fun fromConnectionMode(value: ConnectionMode): String = value.name

    @TypeConverter
    fun toConnectionMode(value: String): ConnectionMode =
        runCatching { ConnectionMode.valueOf(value) }.getOrDefault(ConnectionMode.DIRECT_API)

    @TypeConverter
    fun fromAuthMethod(value: AuthMethod): String = value.name

    @TypeConverter
    fun toAuthMethod(value: String): AuthMethod =
        runCatching { AuthMethod.valueOf(value) }.getOrDefault(AuthMethod.BEARER_TOKEN)

    @TypeConverter
    fun fromConnectionStatus(value: ConnectionStatus): String = value.name

    @TypeConverter
    fun toConnectionStatus(value: String): ConnectionStatus =
        runCatching { ConnectionStatus.valueOf(value) }.getOrDefault(ConnectionStatus.UNTESTED)
}
