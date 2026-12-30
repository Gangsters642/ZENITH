package com.zenith.assistant.ai.adapters

import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.AIResponse
import com.zenith.assistant.ai.AIToolCall
import com.zenith.assistant.ai.AIToolSpec
import com.zenith.assistant.ai.ApiChatMessage
import com.zenith.assistant.ai.ConnectionTestResult
import com.zenith.assistant.ai.ConversationContextBuilder
import com.zenith.assistant.ai.UrlBuilder
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.domain.model.ProviderProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class OpenAICompatibleAdapter(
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
                GatewayHttpException(ConnectionStatus.MODEL_NOT_FOUND, false, "Model name is required.")
            )
        }
        if (profile.authMethod != AuthMethod.NO_AUTH && apiKey.isNullOrBlank()) {
            return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.INVALID_API_KEY, false, "API key is missing for ${profile.displayName}.")
            )
        }

        val queryKeyName = if (profile.authMethod == AuthMethod.QUERY_PARAMETER) {
            profile.authHeaderOrParamName.ifBlank { "key" }
        } else null

        val endpoint = UrlBuilder.buildEndpointUrl(
            rawBaseUrl = profile.baseUrl,
            rawEndpointPath = profile.endpointPath,
            modelName = profile.modelName,
            queryParamName = queryKeyName,
            queryParamValue = if (queryKeyName != null) apiKey else null
        ).getOrElse { err ->
            return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.INVALID_ENDPOINT, false, err.localizedMessage ?: "Invalid URL")
            )
        }

        val messages = contextBuilder.buildMessages(request, profile)
        val payloadWithTools = buildChatPayload(profile, messages, request.availableTools)

        val firstAttempt = executePost(endpoint, profile, apiKey, payloadWithTools)
        // If a custom OpenAI-compatible proxy rejects native `tools` with HTTP 400, retry once without `tools`
        if (firstAttempt.isFailure && request.availableTools.isNotEmpty()) {
            val err = firstAttempt.exceptionOrNull() as? GatewayHttpException
            if (err != null && err.status == ConnectionStatus.UNSUPPORTED_FORMAT) {
                val payloadWithoutTools = buildChatPayload(profile, messages, emptyList())
                return@withContext executePost(endpoint, profile, apiKey, payloadWithoutTools)
            }
        }
        firstAttempt
    }

    private suspend fun executePost(
        endpoint: String,
        profile: ProviderProfile,
        apiKey: String?,
        payload: JSONObject
    ): Result<AIResponse> {
        val httpReqBuilder = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

        GatewayHttpSupport.applyAuthHeaders(httpReqBuilder, profile, apiKey)
        GatewayHttpSupport.applyCustomHeaders(httpReqBuilder, profile.customHeadersJson)

        return try {
            val (code, ok, body) = GatewayHttpSupport.executeCancellable(client, httpReqBuilder.build())
            if (!ok) {
                Result.failure(GatewayHttpSupport.mapHttpFailure(code, body, apiKey))
            } else {
                parseChatResponse(body, profile)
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
            return@withContext ConnectionTestResult(
                ConnectionStatus.INVALID_API_KEY,
                "API key is missing."
            )
        }

        val modelsRes = fetchModels(profile, apiKey)
        if (modelsRes.isSuccess) {
            val models = modelsRes.getOrDefault(emptyList())
            val modelNote = if (profile.modelName.isNotBlank() && models.isNotEmpty() && profile.modelName !in models) {
                "Connected (${models.size} models found; custom model '${profile.modelName}' not in list)."
            } else {
                "Connected (${models.size} models available)."
            }
            return@withContext ConnectionTestResult(ConnectionStatus.CONNECTED, modelNote, models)
        }

        val err = modelsRes.exceptionOrNull() as? GatewayHttpException
        if (err != null && err.status == ConnectionStatus.INVALID_API_KEY) {
            return@withContext ConnectionTestResult(err.status, err.message ?: "Invalid API Key")
        }

        val probe = sendChat(
            profile = profile,
            apiKey = apiKey,
            request = AIRequest(
                conversation = listOf(ChatMessage(content = "Reply with OK.", sender = MessageSender.USER)),
                settings = com.zenith.assistant.domain.model.AppSettings()
            )
        )
        probe.fold(
            onSuccess = { res ->
                ConnectionTestResult(
                    ConnectionStatus.CONNECTED,
                    "Connected via chat probe (${res.modelUsed ?: profile.modelName})."
                )
            },
            onFailure = { failure ->
                val mapped = failure as? GatewayHttpException
                ConnectionTestResult(
                    status = mapped?.status ?: ConnectionStatus.UNKNOWN_ERROR,
                    message = failure.localizedMessage ?: "Connection test failed."
                )
            }
        )
    }

    override suspend fun fetchModels(
        profile: ProviderProfile,
        apiKey: String?
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val queryKeyName = if (profile.authMethod == AuthMethod.QUERY_PARAMETER) {
            profile.authHeaderOrParamName.ifBlank { "key" }
        } else null

        val url = UrlBuilder.buildModelsUrl(
            rawBaseUrl = profile.baseUrl,
            protocol = profile.providerType.protocol,
            queryParamName = queryKeyName,
            queryParamValue = if (queryKeyName != null) apiKey else null
        ).getOrElse { err ->
            return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.INVALID_ENDPOINT, false, err.localizedMessage ?: "Invalid URL")
            )
        }

        val reqBuilder = Request.Builder().url(url).get()
        GatewayHttpSupport.applyAuthHeaders(reqBuilder, profile, apiKey)
        GatewayHttpSupport.applyCustomHeaders(reqBuilder, profile.customHeadersJson)

        try {
            val (code, ok, body) = GatewayHttpSupport.executeCancellable(client, reqBuilder.build())
            if (!ok) {
                return@withContext Result.failure(GatewayHttpSupport.mapHttpFailure(code, body, apiKey))
            }
            val json = JSONObject(body)
            val data = json.optJSONArray("data") ?: return@withContext Result.failure(
                GatewayHttpException(ConnectionStatus.UNSUPPORTED_FORMAT, false, "Unexpected /models response.")
            )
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

    internal fun buildChatPayload(
        profile: ProviderProfile,
        messages: List<ApiChatMessage>,
        tools: List<AIToolSpec> = emptyList()
    ): JSONObject {
        val payload = JSONObject()
        GatewayHttpSupport.parseJsonObjectSafe(profile.customConfigJson)?.let { custom ->
            val keys = custom.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                payload.put(k, custom.get(k))
            }
        }
        payload.put("model", profile.modelName.trim())
        payload.put("stream", false)
        payload.put(
            "messages",
            JSONArray().apply {
                messages.forEach { msg ->
                    put(JSONObject().apply {
                        put("role", msg.role)
                        put("content", msg.content)
                    })
                }
            }
        )
        if (tools.isNotEmpty()) {
            val toolsArray = JSONArray().apply {
                tools.forEach { spec ->
                    val paramsObj = runCatching { JSONObject(spec.parametersSchemaJson) }
                        .getOrElse { JSONObject("""{"type":"object","properties":{}}""") }
                    put(JSONObject().apply {
                        put("type", "function")
                        put("function", JSONObject().apply {
                            put("name", spec.name)
                            put("description", spec.description)
                            put("parameters", paramsObj)
                        })
                    })
                }
            }
            payload.put("tools", toolsArray)
            payload.put("tool_choice", "auto")
        }
        return payload
    }

    internal fun parseChatResponse(rawBody: String, profile: ProviderProfile): Result<AIResponse> {
        if (rawBody.isBlank()) {
            return Result.failure(
                GatewayHttpException(ConnectionStatus.UNSUPPORTED_FORMAT, false, "Provider returned an empty response.")
            )
        }
        return try {
            val json = JSONObject(rawBody)
            val firstChoice = json.optJSONArray("choices")?.optJSONObject(0)
            val messageObj = firstChoice?.optJSONObject("message")

            // CRITICAL FIX: org.json optString() returns literal "null" when JSON value is null
            val hadReasoningOnly = messageObj?.safeNonNullString("content") == null && !messageObj?.safeNonNullString("reasoning_content").isNullOrBlank()
            val content = messageObj?.safeNonNullString("content")
                ?: ""

            val parsedToolCalls = parseNativeToolCalls(messageObj)

            if (content.isBlank() && parsedToolCalls.isEmpty() && !hadReasoningOnly) {
                Result.failure(
                    GatewayHttpException(
                        ConnectionStatus.UNSUPPORTED_FORMAT,
                        false,
                        "Provider returned no text or tool call (finish_reason=${firstChoice?.safeNonNullString("finish_reason") ?: "unknown"})."
                    )
                )
            } else {
                Result.success(
                    AIResponse(
                        text = content,
                        modelUsed = json.safeNonNullString("model") ?: profile.modelName,
                        providerName = profile.displayName,
                        finishReason = firstChoice?.safeNonNullString("finish_reason"),
                        toolCalls = parsedToolCalls
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(
                GatewayHttpException(ConnectionStatus.UNSUPPORTED_FORMAT, false, "Failed to parse provider JSON.", e)
            )
        }
    }

    private fun parseNativeToolCalls(messageObj: JSONObject?): List<AIToolCall> {
        if (messageObj == null || messageObj.isNull("tool_calls")) return emptyList()
        val arr = messageObj.optJSONArray("tool_calls") ?: return emptyList()
        val result = mutableListOf<AIToolCall>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val fn = item.optJSONObject("function") ?: continue
            val name = fn.safeNonNullString("name") ?: continue
            val args = fn.safeNonNullString("arguments") ?: "{}"
            val id = item.safeNonNullString("id") ?: ""
            result.add(AIToolCall(name = name, argumentsJson = args, id = id))
        }
        return result
    }

    private fun JSONObject.safeNonNullString(key: String): String? {
        if (isNull(key)) return null
        return optString(key, "").trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }
}
