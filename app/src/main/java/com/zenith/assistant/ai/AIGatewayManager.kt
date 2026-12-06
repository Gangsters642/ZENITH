package com.zenith.assistant.ai

import com.zenith.assistant.ai.adapters.AnthropicAdapter
import com.zenith.assistant.ai.adapters.GatewayHttpException
import com.zenith.assistant.ai.adapters.GeminiAdapter
import com.zenith.assistant.ai.adapters.OpenAICompatibleAdapter
import com.zenith.assistant.ai.adapters.ProviderAdapter
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderProtocol

class AIGatewayManager(
    private val providerRepository: ProviderRepository,
    private val openAICompatibleAdapter: ProviderAdapter = OpenAICompatibleAdapter(),
    private val geminiAdapter: ProviderAdapter = GeminiAdapter(),
    private val anthropicAdapter: ProviderAdapter = AnthropicAdapter(),
    private val mockAIProvider: MockAIProvider = MockAIProvider()
) : AIProvider {

    suspend fun resolveActiveProfile(settings: AppSettings): ProviderProfile? {
        val profiles = providerRepository.ensureSeeded()
        val enabled = profiles.filter { it.enabled }
        if (enabled.isEmpty()) return null

        return enabled.firstOrNull { it.id == settings.activeProviderId }
            ?: enabled.firstOrNull { it.isDefault }
            ?: enabled.first()
    }

    override suspend fun generateReply(request: AIRequest): Result<AIResponse> {
        val primary = resolveActiveProfile(request.settings)
            ?: return Result.failure(IllegalStateException("No enabled AI provider profile found. Enable or add a provider in Settings."))

        val primaryResult = executeForProfile(primary, request)
        if (primaryResult.isSuccess) return primaryResult

        val primaryError = primaryResult.exceptionOrNull()
        val shouldTryFallback = request.settings.fallbackEnabled &&
            primary.providerType.protocol != ProviderProtocol.MOCK_OFFLINE &&
            isFallbackEligible(primaryError)

        if (!shouldTryFallback) {
            return primaryResult
        }

        val fallbackCandidates = providerRepository.getAllProfiles()
            .filter { it.enabled && it.id != primary.id && it.fallbackPriority > 0 }
            .sortedBy { it.fallbackPriority }

        for (candidate in fallbackCandidates) {
            val fallbackRes = executeForProfile(candidate, request)
            if (fallbackRes.isSuccess) {
                val ok = fallbackRes.getOrThrow()
                return Result.success(
                    ok.copy(
                        usedFallback = true,
                        fallbackReason = "Fallback used: ${candidate.displayName} (primary '${primary.displayName}' failed: ${primaryError?.localizedMessage ?: "error"})"
                    )
                )
            }
        }
        return primaryResult
    }

    override suspend fun testConnection(settings: AppSettings): Result<String> {
        val active = resolveActiveProfile(settings)
            ?: return Result.failure(IllegalStateException("No active provider profile configured."))
        val res = testProfile(active.id)
        return if (res.isSuccess) Result.success(res.message) else Result.failure(IllegalStateException(res.message))
    }

    suspend fun testProfile(profileId: String): ConnectionTestResult {
        val profile = providerRepository.getProfileById(profileId)
            ?: return ConnectionTestResult(ConnectionStatus.UNKNOWN_ERROR, "Profile not found.")

        if (profile.providerType.protocol == ProviderProtocol.MOCK_OFFLINE) {
            providerRepository.updateConnectionStatus(profile.id, ConnectionStatus.CONNECTED, "Offline fallback ready")
            return ConnectionTestResult(ConnectionStatus.CONNECTED, "Mock / Offline Provider ready.")
        }

        val apiKey = providerRepository.getApiKey(profile.id)
        val result = adapterFor(profile).testConnection(profile, apiKey)
        providerRepository.updateConnectionStatus(profile.id, result.status, result.message)
        return result
    }

    suspend fun fetchModelsForProfile(profile: ProviderProfile, pendingApiKey: String): Result<List<String>> {
        if (profile.providerType.protocol == ProviderProtocol.MOCK_OFFLINE) {
            return Result.success(listOf("mock-offline"))
        }
        val effectiveKey = pendingApiKey.trim().ifEmpty { providerRepository.getApiKey(profile.id) }
        return adapterFor(profile).fetchModels(profile, effectiveKey)
    }

    private suspend fun executeForProfile(
        profile: ProviderProfile,
        request: AIRequest
    ): Result<AIResponse> {
        if (profile.providerType.protocol == ProviderProtocol.MOCK_OFFLINE) {
            return mockAIProvider.generateReply(request).map {
                it.copy(providerName = profile.displayName)
            }
        }
        val apiKey = providerRepository.getApiKey(profile.id)
        return adapterFor(profile).sendChat(profile, apiKey, request)
    }

    private fun adapterFor(profile: ProviderProfile): ProviderAdapter {
        return when (profile.providerType.protocol) {
            ProviderProtocol.OPENAI_COMPATIBLE -> openAICompatibleAdapter
            ProviderProtocol.GEMINI_NATIVE -> geminiAdapter
            ProviderProtocol.ANTHROPIC_NATIVE -> anthropicAdapter
            ProviderProtocol.MOCK_OFFLINE -> openAICompatibleAdapter
        }
    }

    private fun isFallbackEligible(error: Throwable?): Boolean {
        val httpErr = error as? GatewayHttpException ?: return true
        return httpErr.retryable || httpErr.status == ConnectionStatus.NETWORK_ERROR || httpErr.status == ConnectionStatus.RATE_LIMITED
    }
}
