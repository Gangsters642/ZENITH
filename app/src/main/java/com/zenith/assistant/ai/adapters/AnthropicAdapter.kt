package com.zenith.assistant.ai.adapters

import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.AIResponse
import com.zenith.assistant.ai.ApiChatMessage
import com.zenith.assistant.ai.ConnectionTestResult
import com.zenith.assistant.ai.ConversationContextBuilder
import com.zenith.assistant.ai.UrlBuilder
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.ProviderProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class AnthropicAdapter(
    private val client: OkHttpClient = GatewayHttpSupport.defaultClient(),
    private val contextBuilder: ConversationContextBuilder = ConversationContextBuilder()
) : ProviderAdapter {

    override suspend fun sendChat(
        profile: ProviderProfile,
        apiKey: String?,
        request: AIRequest
    ): Result<AIResponse> = withContext(Dispatchers.IO) {
        if (profile.modelName.isBlank()) {
            return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.MODEL_NOT_FOUND, false, "Claude model name is required.")
            )
        }
        if (profile.authMethod != AuthMethod.NO_AUTH && apiKey.isNullOrBlank()) {
            return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.INVALID_API_KEY, false, "Anthropic API key is missing.")
            )
        }

        val endpoint = UrlBuilder.buildEndpointUrl(
            rawBaseUrl = profile.baseUrl,
            rawEndpointPath = profile.endpointPath.ifBlank { "/messages" },
            modelName = profile.modelName
        ).getOrElse { err ->
            return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.INVALID_ENDPOINT, false, err.localizedMessage ?: "Invalid Anthropic URL")
            )
        }

        val messages = contextBuilder.buildMessages(request.conversation, request.memoryContext)
        val payload = buildAnthropicPayload(profile, messages)

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
            .header("anthropic-version", ANTHROPIC_VERSION)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

        GatewayHttpSupport.applyAuthHeaders(reqBuilder, profile, apiKey)
        GatewayHttpSupport.applyCustomHeaders(reqBuilder, profile.customHeadersJson)

        try {
            val (code, ok, body) = GatewayHttpSupport.executeCancellable(client, reqBuilder.build())
            if (!ok) {
                Result.failure(GatewayHttpSupport.mapHttpFailure(code, body, apiKey))
            } else {
                parseAnthropicResponse(body, profile)
            }
        } catch (e: Exception) {
            Result.failure(GatewayHttpSupport.mapNetworkException(e, apiKey))
        }
    }

    override suspend fun testConnection(
        profile: ProviderProfile,
        apiKey: String?
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        if (profile.authMethod != AuthMethod.NO_AUTH && apiKey.isNullOrBlank()) {
            return@withContext ConnectionTestResult(ConnectionStatus.INVALID_API_KEY, "Anthropic API key is missing.")
        }
        fetchModels(profile, apiKey).fold(
            onSuccess = { models ->
                ConnectionTestResult(ConnectionStatus.CONNECTED, "Connected to Anthropic (${models.size} models).", models)
            },
            onFailure = { err ->
                val mapped = err as? GatewayHttpException
                ConnectionTestResult(mapped?.status ?: ConnectionStatus.UNKNOWN_ERROR, err.localizedMessage ?: "Anthropic test failed.")
            }
        )
    }

    override suspend fun fetchModels(
        profile: ProviderProfile,
        apiKey: String?
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val url = UrlBuilder.buildModelsUrl(profile.baseUrl, profile.providerType.protocol)
            .getOrElse { err ->
                return@withContext Result.failure(
                    GatewayHttpException(ConnectionStatus.INVALID_ENDPOINT, false, err.localizedMessage ?: "Invalid URL")
                )
            }

        val reqBuilder = Request.Builder()
            .url(url)
            .header("anthropic-version", ANTHROPIC_VERSION)
            .get()

        GatewayHttpSupport.applyAuthHeaders(reqBuilder, profile, apiKey)
        GatewayHttpSupport.applyCustomHeaders(reqBuilder, profile.customHeadersJson)

        try {
            val (code, ok, body) = GatewayHttpSupport.executeCancellable(client, reqBuilder.build())
            if (!ok) return@withContext Result.failure(GatewayHttpSupport.mapHttpFailure(code, body, apiKey))
            val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
            val ids = mutableListOf<String>()
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id")?.trim()
                if (!id.isNullOrEmpty()) ids.add(id)
            }
            Result.success(ids.distinct().sorted())
        } catch (e: Exception) {
            Result.failure(GatewayHttpSupport.mapNetworkException(e, apiKey))
        }
    }

    internal fun buildAnthropicPayload(
        profile: ProviderProfile,
        messages: List<ApiChatMessage>
    ): JSONObject {
        val systemText = messages.firstOrNull { it.role == "system" }?.content
        val msgArray = JSONArray().apply {
            messages.filter { it.role != "system" }.forEach { msg ->
                put(JSONObject().apply {
                    put("role", if (msg.role == "assistant") "assistant" else "user")
                    put("content", msg.content)
                })
            }
        }

        val custom = GatewayHttpSupport.parseJsonObjectSafe(profile.customConfigJson)
        val maxTokens = custom?.optInt("max_tokens", 1024)?.takeIf { it > 0 } ?: 1024

        return JSONObject().apply {
            put("model", profile.modelName.trim())
            put("max_tokens", maxTokens)
            if (!systemText.isNullOrBlank()) put("system", systemText)
            put("messages", msgArray)
        }
    }

    internal fun parseAnthropicResponse(rawBody: String, profile: ProviderProfile): Result<AIResponse> {
        return try {
            val json = JSONObject(rawBody)
            val contentArray = json.optJSONArray("content")
            val sb = StringBuilder()
            if (contentArray != null) {
                for (i in 0 until contentArray.length()) {
                    val block = contentArray.optJSONObject(i)
                    if (block?.optString("type") == "text") {
                        sb.append(block.optString("text"))
                    }
                }
            }
            val text = sb.toString().trim()
            if (text.isEmpty()) {
                Result.failure(GatewayHttpException(ConnectionStatus.UNSUPPORTED_FORMAT, false, "Anthropic returned no text."))
            } else {
                Result.success(
                    AIResponse(
                        text = text,
                        modelUsed = json.optString("model").takeIf { it.isNotBlank() } ?: profile.modelName,
                        providerName = profile.displayName,
                        finishReason = json.optString("stop_reason").takeIf { it.isNotBlank() }
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(GatewayHttpException(ConnectionStatus.UNSUPPORTED_FORMAT, false, "Failed to parse Anthropic JSON.", e))
        }
    }

    companion object {
        const val ANTHROPIC_VERSION = "2023-06-01"
    }
}
