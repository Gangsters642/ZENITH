package com.zenith.assistant.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType

@Entity(
    tableName = "provider_profiles",
    indices = [Index(value = ["updatedAt"])]
)
data class ProviderProfileEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val providerType: ProviderType,
    val connectionMode: ConnectionMode,
    val baseUrl: String,
    val endpointPath: String,
    val modelName: String,
    val authMethod: AuthMethod,
    val authHeaderOrParamName: String,
    val customHeadersJson: String,
    val customConfigJson: String,
    val connectionStatus: ConnectionStatus,
    val lastStatusDetail: String?,
    val enabled: Boolean,
    val isDefault: Boolean,
    val fallbackPriority: Int,
    val createdAt: Long,
    val updatedAt: Long
) {
    fun toDomain(): ProviderProfile = ProviderProfile(
        id = id,
        displayName = displayName,
        providerType = providerType,
        connectionMode = connectionMode,
        baseUrl = baseUrl,
        endpointPath = endpointPath,
        modelName = modelName,
        authMethod = authMethod,
        authHeaderOrParamName = authHeaderOrParamName,
        customHeadersJson = customHeadersJson,
        customConfigJson = customConfigJson,
        connectionStatus = connectionStatus,
        lastStatusDetail = lastStatusDetail,
        enabled = enabled,
        isDefault = isDefault,
        fallbackPriority = fallbackPriority,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    companion object {
        fun fromDomain(profile: ProviderProfile): ProviderProfileEntity = ProviderProfileEntity(
            id = profile.id,
            displayName = profile.displayName.trim(),
            providerType = profile.providerType,
            connectionMode = profile.connectionMode,
            baseUrl = profile.baseUrl.trim(),
            endpointPath = profile.endpointPath.trim(),
            modelName = profile.modelName.trim(),
            authMethod = profile.authMethod,
            authHeaderOrParamName = profile.authHeaderOrParamName.trim(),
            customHeadersJson = profile.customHeadersJson.trim().ifEmpty { "{}" },
            customConfigJson = profile.customConfigJson.trim().ifEmpty { "{}" },
            connectionStatus = profile.connectionStatus,
            lastStatusDetail = profile.lastStatusDetail,
            enabled = profile.enabled,
            isDefault = profile.isDefault,
            fallbackPriority = profile.fallbackPriority,
            createdAt = profile.createdAt,
            updatedAt = profile.updatedAt
        )
    }
}
