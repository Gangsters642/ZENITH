package com.zenith.assistant.data

import com.zenith.assistant.data.local.ProviderProfileDao
import com.zenith.assistant.data.local.ProviderProfileEntity
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
import com.zenith.assistant.security.ApiKeyStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

class ProviderRepository(
    private val dao: ProviderProfileDao,
    private val keyStore: ApiKeyStore
) {
    val profilesFlow: Flow<List<ProviderProfile>> = dao.observeAllProfiles()
        .map { list -> list.map { it.toDomain() } }
        .catch { emit(emptyList()) }

    suspend fun getAllProfiles(): List<ProviderProfile> =
        dao.getAllProfiles().map { it.toDomain() }

    suspend fun getProfileById(id: String): ProviderProfile? =
        dao.getProfileById(id)?.toDomain()

    suspend fun ensureSeeded(): List<ProviderProfile> {
        val current = getAllProfiles()
        if (current.isNotEmpty()) return current

        val mockProfile = ProviderProfile(
            id = MOCK_PROFILE_ID,
            displayName = "Mock / Offline Provider",
            providerType = ProviderType.MOCK,
            connectionMode = ConnectionMode.DIRECT_API,
            baseUrl = "local://mock",
            endpointPath = "",
            modelName = "mock-offline",
            connectionStatus = ConnectionStatus.CONNECTED,
            lastStatusDetail = "Offline fallback ready",
            enabled = true,
            isDefault = true,
            fallbackPriority = 0
        )
        dao.upsertProfile(ProviderProfileEntity.fromDomain(mockProfile))
        return listOf(mockProfile)
    }

    /**
     * Saves or updates a provider profile.
     * Blank [newApiKey] preserves any existing encrypted key without overwriting it.
     * Saving a non-mock profile resets connectionStatus to UNTESTED until a real test passes.
     */
    suspend fun saveProfile(profile: ProviderProfile, newApiKey: String): ProviderProfile {
        val now = System.currentTimeMillis()
        val existing = dao.getProfileById(profile.id)?.toDomain()

        val normalized = profile.copy(
            displayName = profile.displayName.trim().ifEmpty { profile.providerType.displayName },
            baseUrl = profile.baseUrl.trim(),
            endpointPath = profile.endpointPath.trim(),
            modelName = profile.modelName.trim(),
            authHeaderOrParamName = profile.authHeaderOrParamName.trim(),
            customHeadersJson = profile.customHeadersJson.trim().ifEmpty { "{}" },
            customConfigJson = profile.customConfigJson.trim().ifEmpty { "{}" },
            connectionStatus = if (profile.providerType == ProviderType.MOCK) {
                ConnectionStatus.CONNECTED
            } else {
                ConnectionStatus.UNTESTED
            },
            lastStatusDetail = if (profile.providerType == ProviderType.MOCK) {
                "Offline fallback ready"
            } else {
                "Saved (not yet tested)"
            },
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )

        dao.upsertProfile(ProviderProfileEntity.fromDomain(normalized))

        val trimmedKey = newApiKey.trim()
        if (trimmedKey.isNotEmpty()) {
            keyStore.saveKey(normalized.id, trimmedKey)
        }
        return normalized
    }

    suspend fun setDefaultProfile(id: String) {
        dao.clearDefaultFlags()
        dao.setDefaultFlag(id, System.currentTimeMillis())
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        dao.setEnabled(id, enabled, System.currentTimeMillis())
    }

    suspend fun toggleFallback(id: String) {
        val target = getProfileById(id) ?: return
        val newPriority = if (target.fallbackPriority > 0) {
            0
        } else {
            val maxPriority = getAllProfiles().maxOfOrNull { it.fallbackPriority } ?: 0
            maxPriority + 1
        }
        dao.setFallbackPriority(id, newPriority, System.currentTimeMillis())
    }

    suspend fun updateConnectionStatus(id: String, status: ConnectionStatus, detail: String?) {
        dao.updateStatus(id, status.name, detail, System.currentTimeMillis())
    }

    suspend fun deleteApiKey(id: String) {
        keyStore.deleteKey(id)
        dao.updateStatus(id, ConnectionStatus.UNTESTED.name, "API key deleted", System.currentTimeMillis())
    }

    suspend fun deleteProfile(id: String) {
        keyStore.deleteKey(id)
        dao.deleteProfile(id)
    }

    fun getApiKey(id: String): String? = keyStore.getKey(id)
    fun hasApiKey(id: String): Boolean = keyStore.hasKey(id)
    fun getMaskedKey(id: String): String = keyStore.getMaskedKey(id)

    companion object {
        const val MOCK_PROFILE_ID = "zenith-mock-offline"
    }
}
