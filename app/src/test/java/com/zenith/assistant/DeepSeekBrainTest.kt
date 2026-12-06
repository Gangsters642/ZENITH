package com.zenith.assistant

import com.zenith.assistant.ai.AIProviderRouter
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.ConversationContextBuilder
import com.zenith.assistant.ai.DeepSeekAIProvider
import com.zenith.assistant.ai.DeepSeekUrlResolver
import com.zenith.assistant.ai.MockAIProvider
import com.zenith.assistant.domain.model.AIProviderType
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MessageSender
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekBrainTest {

    @Test
    fun urlResolverDoesNotDuplicateChatCompletionsPath() {
        val baseOnly = DeepSeekUrlResolver.resolveChatCompletionsUrl("https://api.deepseek.com").getOrThrow()
        assertEquals("https://api.deepseek.com/chat/completions", baseOnly)

        val withV1 = DeepSeekUrlResolver.resolveChatCompletionsUrl("https://api.deepseek.com/v1/").getOrThrow()
        assertEquals("https://api.deepseek.com/v1/chat/completions", withV1)

        val alreadyFull = DeepSeekUrlResolver.resolveChatCompletionsUrl("https://api.deepseek.com/v1/chat/completions").getOrThrow()
        assertEquals("https://api.deepseek.com/v1/chat/completions", alreadyFull)

        assertTrue(DeepSeekUrlResolver.resolveChatCompletionsUrl("").isFailure)
        assertTrue(DeepSeekUrlResolver.resolveChatCompletionsUrl("api.deepseek.com").isFailure)
    }

    @Test
    fun contextBuilderPreservesRolesFiltersErrorsAndRespectsLimits() {
        val builder = ConversationContextBuilder(maxHistoryMessages = 4, maxContextChars = 5000)
        val history = listOf(
            ChatMessage(content = "Welcome to ZENITH. Type a message.", sender = MessageSender.AI),
            ChatMessage(content = "First question", sender = MessageSender.USER),
            ChatMessage(content = "First answer", sender = MessageSender.AI),
            ChatMessage(content = "Network failed", sender = MessageSender.AI, isError = true),
            ChatMessage(content = "Second question", sender = MessageSender.USER),
            ChatMessage(content = "Second answer", sender = MessageSender.AI),
            ChatMessage(content = "Third question", sender = MessageSender.USER)
        )

        val built = builder.buildMessages(history)
        assertEquals("system", built.first().role)
        assertEquals(5, built.size) // 1 system + 4 most recent valid messages
        assertEquals("First answer", built[1].content)
        assertEquals("assistant", built[1].role)
        assertEquals("Third question", built.last().content)
        assertEquals("user", built.last().role)
    }

    @Test
    fun deepSeekSerializationParsingAndErrorRedaction() {
        val provider = DeepSeekAIProvider()
        val payload = provider.buildRequestPayload(
            model = "custom-deepseek-model",
            messages = listOf(
                com.zenith.assistant.ai.ApiChatMessage("system", "You are ZENITH."),
                com.zenith.assistant.ai.ApiChatMessage("user", "Salam!")
            )
        )
        assertEquals("custom-deepseek-model", payload.getString("model"))
        assertFalse(payload.getBoolean("stream"))
        assertEquals(2, payload.getJSONArray("messages").length())

        val validJson = """
            {
              "id": "chatcmpl-123",
              "model": "custom-deepseek-model",
              "choices": [
                {
                  "index": 0,
                  "message": { "role": "assistant", "content": "Walaikum Assalam! How can I help?" },
                  "finish_reason": "stop"
                }
              ]
            }
        """.trimIndent()
        val parsed = provider.parseSuccessResponse(validJson).getOrThrow()
        assertEquals("Walaikum Assalam! How can I help?", parsed.text)
        assertEquals("custom-deepseek-model", parsed.modelUsed)

        val secretKey = "sk-super-secret-test-key-9999"
        val authErr = provider.mapHttpError(401, """{"error":{"message":"Invalid key $secretKey"}}""", secretKey)
        assertFalse(authErr.message.orEmpty().contains(secretKey))
        assertTrue(authErr.message.orEmpty().contains("Authentication failed"))

        val rateErr = provider.mapHttpError(429, """{"error":{"message":"Too many requests"}}""", secretKey)
        assertTrue(rateErr.message.orEmpty().contains("Rate limit"))
    }

    @Test
    fun routerDoesNotSilentlyFallbackToMockWhenDeepSeekSelected() = runTest {
        val router = AIProviderRouter(
            mockProvider = MockAIProvider(simulatedDelayMs = 0),
            deepSeekProvider = DeepSeekAIProvider()
        )
        val unconfiguredDeepSeek = AppSettings(
            providerType = AIProviderType.DEEPSEEK,
            apiEndpoint = "",
            modelName = "",
            apiKey = ""
        )
        val result = router.generateReply(
            AIRequest(
                conversation = listOf(ChatMessage(content = "Hello", sender = MessageSender.USER)),
                settings = unconfiguredDeepSeek
            )
        )
        assertTrue("Expected explicit error when DeepSeek is unconfigured", result.isFailure)
    }

    @Test
    fun apiKeyMaskingNeverExposesFullSecret() {
        val settings = AppSettings(apiKey = "sk-live-1234567890abcd")
        val masked = settings.maskedApiKey()
        assertEquals("••••••••abcd", masked)
        assertFalse(masked.contains("sk-live"))
    }
}
