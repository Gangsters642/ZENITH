package com.zenith.assistant

import com.zenith.assistant.ai.AIGatewayManager
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.AIResponse
import com.zenith.assistant.ai.ApiChatMessage
import com.zenith.assistant.ai.ConnectionTestResult
import com.zenith.assistant.ai.UrlBuilder
import com.zenith.assistant.ai.adapters.AnthropicAdapter
import com.zenith.assistant.ai.adapters.GatewayHttpException
import com.zenith.assistant.ai.adapters.GatewayHttpSupport
import com.zenith.assistant.ai.adapters.GeminiAdapter
import com.zenith.assistant.ai.adapters.OpenAICompatibleAdapter
import com.zenith.assistant.ai.adapters.ProviderAdapter
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.local.ProviderProfileDao
import com.zenith.assistant.data.local.ProviderProfileEntity
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
import com.zenith.assistant.security.AndroidKeystoreApiKeyVault
import com.zenith.assistant.security.ApiKeyStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiProviderGatewayTest {

    private class FakeKeyStore : ApiKeyStore {
        private val map = mutableMapOf<String, String>()
        override fun saveKey(profileId: String, apiKey: String) { map[profileId] = apiKey }
        override fun getKey(profileId: String): String? = map[profileId]
        override fun deleteKey(profileId: String) { map.remove(profileId) }
        override fun hasKey(profileId: String): Boolean = map.containsKey(profileId)
        override fun getMaskedKey(profileId: String): String =
            AndroidKeystoreApiKeyVault.maskSecret(map[profileId].orEmpty())
    }

    private class FakeProviderDao : ProviderProfileDao {
        private val flow = MutableStateFlow<List<ProviderProfileEntity>>(emptyList())
        override fun observeAllProfiles(): Flow<List<ProviderProfileEntity>> = flow
        override suspend fun getAllProfiles(): List<ProviderProfileEntity> = flow.value
        override suspend fun getProfileById(id: String): ProviderProfileEntity? = flow.value.firstOrNull { it.id == id }
        override suspend fun upsertProfile(profile: ProviderProfileEntity) {
            flow.value = flow.value.filterNot { it.id == profile.id } + profile
        }
        override suspend fun clearDefaultFlags() {
            flow.value = flow.value.map { it.copy(isDefault = false) }
        }
        override suspend fun setDefaultFlag(id: String, updatedAt: Long) {
            flow.value = flow.value.map { if (it.id == id) it.copy(isDefault = true, updatedAt = updatedAt) else it }
        }
        override suspend fun setEnabled(id: String, enabled: Boolean, updatedAt: Long) {
            flow.value = flow.value.map { if (it.id == id) it.copy(enabled = enabled, updatedAt = updatedAt) else it }
        }
        override suspend fun setFallbackPriority(id: String, priority: Int, updatedAt: Long) {
            flow.value = flow.value.map { if (it.id == id) it.copy(fallbackPriority = priority, updatedAt = updatedAt) else it }
        }
        override suspend fun updateStatus(id: String, status: String, detail: String?, updatedAt: Long) {
            val parsed = ConnectionStatus.valueOf(status)
            flow.value = flow.value.map {
                if (it.id == id) it.copy(connectionStatus = parsed, lastStatusDetail = detail, updatedAt = updatedAt) else it
            }
        }
        override suspend fun deleteProfile(id: String) {
            flow.value = flow.value.filterNot { it.id == id }
        }
    }

    @Test
    fun all13ProvidersAreRegistered() {
        assertEquals(13, ProviderType.entries.size)
    }

    @Test
    fun urlBuilderAvoidsDuplicateSlashesAndPathsAndSupportsQueryParams() {
        val clean = UrlBuilder.buildEndpointUrl("https://100milionseek.top/v1/", "/chat/completions").getOrThrow()
        assertEquals("https://100milionseek.top/v1/chat/completions", clean)

        val noDup = UrlBuilder.buildEndpointUrl("https://100milionseek.top/v1/chat/completions", "/chat/completions").getOrThrow()
        assertEquals("https://100milionseek.top/v1/chat/completions", noDup)

        val gemini = UrlBuilder.buildEndpointUrl(
            rawBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
            rawEndpointPath = "/models/{model}:generateContent",
            modelName = "gemini-2.5-flash",
            queryParamName = "key",
            queryParamValue = "test123"
        ).getOrThrow()
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=test123", gemini)

        assertTrue(UrlBuilder.isInsecureHttp("http://localhost:8080/v1"))
        assertFalse(UrlBuilder.isInsecureHttp("https://api.deepseek.com/v1"))
    }

    @Test
    fun blankApiKeyDuringEditPreservesExistingEncryptedSecret() = runTest {
        val repo = ProviderRepository(FakeProviderDao(), FakeKeyStore())
        val initial = ProviderProfile(
            id = "p1",
            displayName = "DeepSeek Personal",
            providerType = ProviderType.DEEPSEEK,
            baseUrl = "https://api.deepseek.com/v1",
            endpointPath = "/chat/completions",
            modelName = "deepseek-chat"
        )
        repo.saveProfile(initial, "hms-secret-key-ORVo")
        assertEquals("hms-secret-key-ORVo", repo.getApiKey("p1"))
        assertEquals("hms-••••••••ORVo", repo.getMaskedKey("p1"))

        // Edit display name with blank API key -> must preserve old secret
        repo.saveProfile(initial.copy(displayName = "DeepSeek Main"), "")
        assertEquals("hms-secret-key-ORVo", repo.getApiKey("p1"))
        assertEquals(ConnectionStatus.UNTESTED, repo.getProfileById("p1")?.connectionStatus)
    }

    @Test
    fun adaptersSerializeAndParseOpenAIGeminiAndAnthropic() {
        val msgs = listOf(ApiChatMessage("system", "You are ZENITH."), ApiChatMessage("user", "Hello"))

        // OpenAI-compatible
        val openAi = OpenAICompatibleAdapter()
        val openAiProfile = ProviderProfile(
            displayName = "OpenAI-Compatible",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "https://example.com/v1",
            endpointPath = "/chat/completions",
            modelName = "deepseek-v4.1-flash-free",
            customConfigJson = "{\"temperature\":0.65,\"max_tokens\":1024}"
        )
        val openAiPayload = openAi.buildChatPayload(openAiProfile, msgs)
        assertEquals("deepseek-v4.1-flash-free", openAiPayload.getString("model"))
        assertEquals(0.65, openAiPayload.getDouble("temperature"), 0.001)
        assertEquals(1024, openAiPayload.getInt("max_tokens"))

        // Gemini native
        val gemini = GeminiAdapter()
        val geminiProfile = ProviderProfile(
            displayName = "Gemini",
            providerType = ProviderType.GOOGLE_GEMINI,
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            endpointPath = "/models/{model}:generateContent",
            modelName = "gemini-2.5-flash"
        )
        val geminiPayload = gemini.buildGeminiPayload(geminiProfile, msgs)
        assertTrue(geminiPayload.has("systemInstruction"))
        assertEquals(1, geminiPayload.getJSONArray("contents").length())
        val geminiParsed = gemini.parseGeminiResponse(
            """{"candidates":[{"content":{"parts":[{"text":"Hi from Gemini"}]},"finishReason":"STOP"}]}""",
            geminiProfile
        ).getOrThrow()
        assertEquals("Hi from Gemini", geminiParsed.text)

        // Anthropic native
        val anthropic = AnthropicAdapter()
        val claudeProfile = ProviderProfile(
            displayName = "Claude",
            providerType = ProviderType.ANTHROPIC_CLAUDE,
            baseUrl = "https://api.anthropic.com/v1",
            endpointPath = "/messages",
            modelName = "claude-sonnet-4-5"
        )
        val claudePayload = anthropic.buildAnthropicPayload(claudeProfile, msgs)
        assertEquals("You are ZENITH.", claudePayload.getString("system"))
        val claudeParsed = anthropic.parseAnthropicResponse(
            """{"model":"claude-sonnet-4-5","content":[{"type":"text","text":"Hi from Claude"}],"stop_reason":"end_turn"}""",
            claudeProfile
        ).getOrThrow()
        assertEquals("Hi from Claude", claudeParsed.text)
    }

    @Test
    fun explicitFallbackRoutesToBackupProfileAndInformsUser() = runTest {
        val repo = ProviderRepository(FakeProviderDao(), FakeKeyStore())
        val primary = repo.saveProfile(
            ProviderProfile(
                id = "primary",
                displayName = "Primary DeepSeek",
                providerType = ProviderType.DEEPSEEK,
                connectionMode = ConnectionMode.DIRECT_API,
                baseUrl = "https://api.deepseek.com/v1",
                endpointPath = "/chat/completions",
                modelName = "deepseek-chat",
                authMethod = AuthMethod.BEARER_TOKEN
            ),
            "sk-primary"
        )
        val backup = repo.saveProfile(
            ProviderProfile(
                id = "backup",
                displayName = "Backup OpenRouter",
                providerType = ProviderType.OPENROUTER,
                connectionMode = ConnectionMode.DIRECT_API,
                baseUrl = "https://openrouter.ai/api/v1",
                endpointPath = "/chat/completions",
                modelName = "deepseek/deepseek-chat",
                fallbackPriority = 1
            ),
            "sk-backup"
        )

        val stubAdapter = object : ProviderAdapter {
            override suspend fun sendChat(profile: ProviderProfile, apiKey: String?, request: AIRequest): Result<AIResponse> {
                return if (profile.id == primary.id) {
                    Result.failure(GatewayHttpException(ConnectionStatus.RATE_LIMITED, true, "HTTP 429: Rate limit"))
                } else {
                    Result.success(AIResponse(text = "Answered by backup", modelUsed = profile.modelName, providerName = profile.displayName))
                }
            }
            override suspend fun testConnection(profile: ProviderProfile, apiKey: String?) =
                ConnectionTestResult(ConnectionStatus.CONNECTED, "OK")
            override suspend fun fetchModels(profile: ProviderProfile, apiKey: String?) = Result.success(emptyList<String>())
        }

        val gateway = AIGatewayManager(repo, openAICompatibleAdapter = stubAdapter)
        val req = AIRequest(
            conversation = listOf(ChatMessage(content = "Hello", sender = MessageSender.USER)),
            settings = AppSettings(activeProviderId = primary.id, fallbackEnabled = true)
        )

        val res = gateway.generateReply(req).getOrThrow()
        assertEquals("Answered by backup", res.text)
        assertTrue(res.usedFallback)
        assertTrue(res.fallbackReason.orEmpty().contains(backup.displayName))

        // Secret redaction check
        val secret = "sk-never-log-this-999"
        val err = GatewayHttpSupport.mapHttpFailure(401, "Bad key $secret", secret)
        assertFalse(err.message.orEmpty().contains(secret))
    }
}
