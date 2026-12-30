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

class GeminiAdapter(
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
                GatewayHttpException(ConnectionStatus.MODEL_NOT_FOUND, false, "Gemini model name is required.")
            )
        }
        if (profile.authMethod != AuthMethod.NO_AUTH && apiKey.isNullOrBlank()) {
            return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.INVALID_API_KEY, false, "Gemini API key is missing.")
            )
        }

        val queryParamName = if (profile.authMethod == AuthMethod.QUERY_PARAMETER) {
            profile.authHeaderOrParamName.ifBlank { "key" }
        } else null

        val path = profile.endpointPath.ifBlank { "/models/{model}:generateContent" }
        val endpoint = UrlBuilder.buildEndpointUrl(
            rawBaseUrl = profile.baseUrl,
            rawEndpointPath = path,
            modelName = profile.modelName,
            queryParamName = queryParamName,
            queryParamValue = if (queryParamName != null) apiKey else null
        ).getOrElse { err ->
            return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.INVALID_ENDPOINT, false, err.localizedMessage ?: "Invalid Gemini URL")
            )
        }

        val messages = contextBuilder.buildMessages(request, profile)
        val payload = buildGeminiPayload(profile, messages)

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

        GatewayHttpSupport.applyAuthHeaders(reqBuilder, profile, apiKey)
        GatewayHttpSupport.applyCustomHeaders(reqBuilder, profile.customHeadersJson)

        try {
            val (code, ok, body) = GatewayHttpSupport.executeCancellable(client, reqBuilder.build())
            if (!ok) {
                Result.failure(GatewayHttpSupport.mapHttpFailure(code, body, apiKey))
            } else {
                parseGeminiResponse(body, profile)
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
            return@withContext ConnectionTestResult(ConnectionStatus.INVALID_API_KEY, "Gemini API key is missing.")
        }
        fetchModels(profile, apiKey).fold(
            onSuccess = { models ->
                ConnectionTestResult(ConnectionStatus.CONNECTED, "Connected to Gemini (${models.size} models).", models)
            },
            onFailure = { err ->
                val mapped = err as? GatewayHttpException
                ConnectionTestResult(mapped?.status ?: ConnectionStatus.UNKNOWN_ERROR, err.localizedMessage ?: "Gemini test failed.")
            }
        )
    }

    override suspend fun fetchModels(
        profile: ProviderProfile,
        apiKey: String?
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val queryParamName = if (profile.authMethod == AuthMethod.QUERY_PARAMETER) {
            profile.authHeaderOrParamName.ifBlank { "key" }
        } else null

        val url = UrlBuilder.buildModelsUrl(
            rawBaseUrl = profile.baseUrl,
            protocol = profile.providerType.protocol,
            queryParamName = queryParamName,
            queryParamValue = if (queryParamName != null) apiKey else null
        ).getOrElse { err ->
            return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.INVALID_ENDPOINT, false, err.localizedMessage ?: "Invalid Gemini URL")
            )
        }

        val reqBuilder = Request.Builder().url(url).get()
        GatewayHttpSupport.applyAuthHeaders(reqBuilder, profile, apiKey)
        GatewayHttpSupport.applyCustomHeaders(reqBuilder, profile.customHeadersJson)

        try {
            val (code, ok, body) = GatewayHttpSupport.executeCancellable(client, reqBuilder.build())
            if (!ok) return@withContext Result.failure(GatewayHttpSupport.mapHttpFailure(code, body, apiKey))
            val modelsArr = JSONObject(body).optJSONArray("models") ?: JSONArray()
            val names = mutableListOf<String>()
            for (i in 0 until modelsArr.length()) {
                val rawName = modelsArr.optJSONObject(i)?.optString("name")?.removePrefix("models/")?.trim()
                if (!rawName.isNullOrEmpty()) names.add(rawName)
            }
            Result.success(names.distinct().sorted())
        } catch (e: Exception) {
            Result.failure(GatewayHttpSupport.mapNetworkException(e, apiKey))
        }
    }

    internal fun buildGeminiPayload(
        profile: ProviderProfile,
        messages: List<ApiChatMessage>
    ): JSONObject {
        val systemText = messages.firstOrNull { it.role == "system" }?.content
        val contents = JSONArray().apply {
            messages.filter { it.role != "system" }.forEach { msg ->
                put(JSONObject().apply {
                    put("role", if (msg.role == "assistant") "model" else "user")
                    put("parts", JSONArray().put(JSONObject().put("text", msg.content)))
                })
            }
        }

        val payload = JSONObject().apply {
            if (!systemText.isNullOrBlank()) {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
            }
            put("contents", contents)
        }

        GatewayHttpSupport.parseJsonObjectSafe(profile.customConfigJson)?.let { custom ->
            val genConfig = JSONObject()
            if (custom.has("temperature")) genConfig.put("temperature", custom.get("temperature"))
            if (custom.has("max_tokens")) genConfig.put("maxOutputTokens", custom.get("max_tokens"))
            if (custom.has("maxOutputTokens")) genConfig.put("maxOutputTokens", custom.get("maxOutputTokens"))
            if (genConfig.length() > 0) payload.put("generationConfig", genConfig)
        }
        return payload
    }

    internal fun parseGeminiResponse(rawBody: String, profile: ProviderProfile): Result<AIResponse> {
        return try {
            val json = JSONObject(rawBody)
            val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
            val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
            val textBuilder = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val partObj = parts.optJSONObject(i)
                    if (partObj?.optBoolean("thought", false) == true) continue
                    val partText = partObj?.optString("text")
                    if (!partText.isNullOrEmpty()) textBuilder.append(partText)
                }
            }
            val finalText = textBuilder.toString().trim()
            if (finalText.isEmpty()) {
                Result.failure(GatewayHttpException(ConnectionStatus.UNSUPPORTED_FORMAT, false, "Gemini returned no text."))
            } else {
                Result.success(
                    AIResponse(
                        text = finalText,
                        modelUsed = json.optString("modelVersion").takeIf { it.isNotBlank() } ?: profile.modelName,
                        providerName = profile.displayName,
                        finishReason = candidate?.optString("finishReason")?.takeIf { it.isNotBlank() }
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(GatewayHttpException(ConnectionStatus.UNSUPPORTED_FORMAT, false, "Failed to parse Gemini JSON.", e))
        }
    }
}
