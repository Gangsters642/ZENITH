#!/usr/bin/env bash
set -e

if [ ! -f "settings.gradle.kts" ] || [ ! -d "app/src/main/java/com/zenith/assistant" ]; then
    echo "ERROR: Run this inside the root ~/ZENITH folder."
    exit 1
fi

BASE_PKG="app/src/main/java/com/zenith/assistant"
TEST_PKG="app/src/test/java/com/zenith/assistant"

echo "[Part 2/2] Writing URL Builder, Adapters, AIGatewayManager, ViewModels, Screenshot-Matched UI, and Tests..."

# Clean up superseded Phase-2.5 single-provider files
rm -f "$BASE_PKG/ai/DeepSeekAIProvider.kt"
rm -f "$BASE_PKG/ai/DeepSeekUrlResolver.kt"
rm -f "$BASE_PKG/ai/AIProviderRouter.kt"
rm -f "$TEST_PKG/DeepSeekBrainTest.kt"

cat << 'EOF' > "$BASE_PKG/ai/AIModels.kt"
package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.MemoryItem

data class AIToolSpec(
    val name: String,
    val description: String
)

data class AIToolCall(
    val name: String,
    val argumentsJson: String
)

data class AIRequest(
    val conversation: List<ChatMessage>,
    val settings: AppSettings,
    val memoryContext: List<MemoryItem> = emptyList(),
    val availableTools: List<AIToolSpec> = emptyList()
)

data class AIResponse(
    val text: String,
    val modelUsed: String? = null,
    val providerName: String? = null,
    val finishReason: String? = null,
    val usedFallback: Boolean = false,
    val fallbackReason: String? = null,
    val toolCalls: List<AIToolCall> = emptyList()
)

data class ConnectionTestResult(
    val status: ConnectionStatus,
    val message: String,
    val discoveredModels: List<String> = emptyList()
) {
    val isSuccess: Boolean get() = status == ConnectionStatus.CONNECTED
}
EOF

cat << 'EOF' > "$BASE_PKG/ai/AIProvider.kt"
package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings

interface AIProvider {
    suspend fun generateReply(request: AIRequest): Result<AIResponse>
    suspend fun testConnection(settings: AppSettings): Result<String>
}
EOF

cat << 'EOF' > "$BASE_PKG/ai/UrlBuilder.kt"
package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.ProviderProtocol
import java.net.URLEncoder

object UrlBuilder {

    fun isInsecureHttp(url: String): Boolean =
        url.trim().lowercase().startsWith("http://")

    /**
     * Safely joins baseUrl and endpointPath without duplicate slashes or duplicated path segments,
     * substitutes {model} placeholder if present, and appends optional query parameter.
     */
    fun buildEndpointUrl(
        rawBaseUrl: String,
        rawEndpointPath: String,
        modelName: String = "",
        queryParamName: String? = null,
        queryParamValue: String? = null
    ): Result<String> {
        val base = rawBaseUrl.trim().trimEnd('/')
        if (base.isEmpty()) {
            return Result.failure(IllegalStateException("Base URL is empty."))
        }
        if (!base.startsWith("https://") && !base.startsWith("http://")) {
            return Result.failure(IllegalArgumentException("Base URL must start with https:// or http://"))
        }

        val substitutedPath = rawEndpointPath.trim()
            .replace("{model}", modelName.trim())
            .trimStart('/')

        val combined = when {
            substitutedPath.isEmpty() -> base
            base.lowercase().endsWith("/${substitutedPath.lowercase()}") -> base
            else -> "$base/$substitutedPath"
        }

        return Result.success(appendQueryParam(combined, queryParamName, queryParamValue))
    }

    fun buildModelsUrl(
        rawBaseUrl: String,
        protocol: ProviderProtocol,
        queryParamName: String? = null,
        queryParamValue: String? = null
    ): Result<String> {
        val base = rawBaseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://") && !base.startsWith("http://")) {
            return Result.failure(IllegalArgumentException("Invalid Base URL."))
        }
        val cleanBase = base
            .removeSuffix("/chat/completions")
            .removeSuffix("/messages")
            .trimEnd('/')

        val modelsUrl = when (protocol) {
            ProviderProtocol.OPENAI_COMPATIBLE,
            ProviderProtocol.GEMINI_NATIVE,
            ProviderProtocol.ANTHROPIC_NATIVE -> "$cleanBase/models"
            ProviderProtocol.MOCK_OFFLINE -> return Result.failure(IllegalStateException("Mock provider has no remote models endpoint."))
        }
        return Result.success(appendQueryParam(modelsUrl, queryParamName, queryParamValue))
    }

    private fun appendQueryParam(url: String, name: String?, value: String?): String {
        val k = name?.trim().orEmpty()
        val v = value?.trim().orEmpty()
        if (k.isEmpty() || v.isEmpty()) return url
        val separator = if (url.contains("?")) "&" else "?"
        val encKey = URLEncoder.encode(k, "UTF-8")
        val encVal = URLEncoder.encode(v, "UTF-8")
        return "$url$separator$encKey=$encVal"
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/ai/adapters/ProviderAdapter.kt"
package com.zenith.assistant.ai.adapters

import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.AIResponse
import com.zenith.assistant.ai.ConnectionTestResult
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.ProviderProfile
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

interface ProviderAdapter {
    suspend fun sendChat(
        profile: ProviderProfile,
        apiKey: String?,
        request: AIRequest
    ): Result<AIResponse>

    suspend fun testConnection(
        profile: ProviderProfile,
        apiKey: String?
    ): ConnectionTestResult

    suspend fun fetchModels(
        profile: ProviderProfile,
        apiKey: String?
    ): Result<List<String>>
}

class GatewayHttpException(
    val status: ConnectionStatus,
    val retryable: Boolean,
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

object GatewayHttpSupport {

    fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun applyAuthHeaders(
        builder: Request.Builder,
        profile: ProviderProfile,
        apiKey: String?
    ) {
        val key = apiKey?.trim().orEmpty()
        val headerName = profile.authHeaderOrParamName.trim()

        when (profile.authMethod) {
            AuthMethod.BEARER_TOKEN -> {
                if (key.isNotEmpty()) {
                    val targetHeader = headerName.ifEmpty { "Authorization" }
                    builder.header(targetHeader, "Bearer $key")
                }
            }
            AuthMethod.API_KEY_HEADER -> {
                if (key.isNotEmpty()) {
                    val targetHeader = headerName.ifEmpty { "x-api-key" }
                    builder.header(targetHeader, key)
                }
            }
            AuthMethod.CUSTOM_AUTH -> {
                if (key.isNotEmpty() && headerName.isNotEmpty()) {
                    builder.header(headerName, key)
                }
            }
            AuthMethod.QUERY_PARAMETER,
            AuthMethod.NO_AUTH -> Unit
        }
    }

    fun applyCustomHeaders(builder: Request.Builder, customHeadersJson: String) {
        val raw = customHeadersJson.trim()
        if (raw.isEmpty() || raw == "{}") return
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) {
                    builder.header(k.trim(), v.trim())
                }
            }
        }
    }

    fun parseJsonObjectSafe(raw: String): JSONObject? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "{}") return null
        return runCatching { JSONObject(trimmed) }.getOrNull()
    }

    suspend fun executeCancellable(
        client: OkHttpClient,
        request: Request
    ): Triple<Int, Boolean, String> = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    val body = res.body?.string().orEmpty()
                    if (cont.isActive) cont.resume(Triple(res.code, res.isSuccessful, body))
                }
            }
        })
    }

    fun mapHttpFailure(code: Int, rawBody: String, apiKey: String?): GatewayHttpException {
        val safeDetail = redact(extractErrorMessage(rawBody), apiKey)
        return when (code) {
            400 -> {
                val isModelErr = safeDetail.contains("model", ignoreCase = true)
                GatewayHttpException(
                    status = if (isModelErr) ConnectionStatus.MODEL_NOT_FOUND else ConnectionStatus.UNSUPPORTED_FORMAT,
                    retryable = false,
                    message = "HTTP 400: ${safeDetail.ifBlank { "Invalid request format or model name." }}"
                )
            }
            401, 403 -> GatewayHttpException(
                status = ConnectionStatus.INVALID_API_KEY,
                retryable = false,
                message = "HTTP $code: Authentication failed. Check your API key and auth method."
            )
            404 -> {
                val isModelErr = safeDetail.contains("model", ignoreCase = true)
                GatewayHttpException(
                    status = if (isModelErr) ConnectionStatus.MODEL_NOT_FOUND else ConnectionStatus.INVALID_ENDPOINT,
                    retryable = false,
                    message = "HTTP 404: ${safeDetail.ifBlank { "Endpoint path or model not found." }}"
                )
            }
            429 -> GatewayHttpException(
                status = ConnectionStatus.RATE_LIMITED,
                retryable = true,
                message = "HTTP 429: Rate limit or quota exceeded. $safeDetail".trim()
            )
            in 500..599 -> GatewayHttpException(
                status = ConnectionStatus.UNKNOWN_ERROR,
                retryable = true,
                message = "HTTP $code: Provider server error. $safeDetail".trim()
            )
            else -> GatewayHttpException(
                status = ConnectionStatus.UNKNOWN_ERROR,
                retryable = false,
                message = "HTTP $code: ${safeDetail.ifBlank { "Unexpected provider error." }}"
            )
        }
    }

    fun mapNetworkException(e: Exception, apiKey: String?): GatewayHttpException {
        return when (e) {
            is SocketTimeoutException -> GatewayHttpException(
                status = ConnectionStatus.NETWORK_ERROR,
                retryable = true,
                message = "Request timed out while contacting provider.",
                cause = e
            )
            is UnknownHostException -> GatewayHttpException(
                status = ConnectionStatus.INVALID_ENDPOINT,
                retryable = true,
                message = "Could not resolve host. Verify the Base URL and internet connection.",
                cause = e
            )
            else -> GatewayHttpException(
                status = ConnectionStatus.NETWORK_ERROR,
                retryable = true,
                message = "Network error: ${redact(e.localizedMessage ?: "Connection failed", apiKey)}",
                cause = e
            )
        }
    }

    fun redact(text: String, apiKey: String?): String {
        val secret = apiKey?.trim().orEmpty()
        return if (secret.isEmpty()) text else text.replace(secret, "[REDACTED]")
    }

    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return runCatching {
            val json = JSONObject(body)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: body.take(160)
        }.getOrElse { body.take(160) }
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/ai/adapters/OpenAICompatibleAdapter.kt"
package com.zenith.assistant.ai.adapters

import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.ai.AIResponse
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

        val messages = contextBuilder.buildMessages(request.conversation, request.memoryContext)
        val payload = buildChatPayload(profile, messages)

        val httpReqBuilder = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

        GatewayHttpSupport.applyAuthHeaders(httpReqBuilder, profile, apiKey)
        GatewayHttpSupport.applyCustomHeaders(httpReqBuilder, profile.customHeadersJson)

        try {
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

        // Prefer lightweight GET /models first to avoid unnecessary token spend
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

        // Fallback: minimal 1-message probe if provider does not expose GET /models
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
        messages: List<ApiChatMessage>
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
            val content = firstChoice?.optJSONObject("message")?.optString("content")?.trim()
            if (content.isNullOrEmpty()) {
                Result.failure(
                    GatewayHttpException(ConnectionStatus.UNSUPPORTED_FORMAT, false, "No message content in response.")
                )
            } else {
                Result.success(
                    AIResponse(
                        text = content,
                        modelUsed = json.optString("model").takeIf { it.isNotBlank() } ?: profile.modelName,
                        providerName = profile.displayName,
                        finishReason = firstChoice.optString("finish_reason").takeIf { it.isNotBlank() }
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(
                GatewayHttpException(ConnectionStatus.UNSUPPORTED_FORMAT, false, "Failed to parse provider JSON.", e)
            )
        }
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/ai/adapters/GeminiAdapter.kt"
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

        val messages = contextBuilder.buildMessages(request.conversation, request.memoryContext)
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
                    val partText = parts.optJSONObject(i)?.optString("text")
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
EOF
cat << 'EOF' > "$BASE_PKG/ai/adapters/AnthropicAdapter.kt"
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
EOF

cat << 'EOF' > "$BASE_PKG/ai/AIGatewayManager.kt"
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
EOF

cat << 'EOF' > "$BASE_PKG/data/ChatRepository.kt"
package com.zenith.assistant.data

import com.zenith.assistant.ai.AIProvider
import com.zenith.assistant.ai.AIRequest
import com.zenith.assistant.data.local.ConversationDao
import com.zenith.assistant.data.local.ConversationEntity
import com.zenith.assistant.data.local.MessageEntity
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.Conversation
import com.zenith.assistant.domain.model.MemoryItem
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.memory.ExtractionResult
import com.zenith.assistant.memory.MemoryExtractor
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.memory.SaveOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SendMessageOutcome(
    val aiMessage: ChatMessage,
    val memoryNotice: String? = null,
    val autoSavedMemoryId: String? = null,
    val fallbackNotice: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatRepository(
    private val aiProvider: AIProvider,
    private val conversationDao: ConversationDao,
    private val memoryManager: MemoryManager,
    private val memoryExtractor: MemoryExtractor = MemoryExtractor(),
    private val injectMemoryIntoPrompt: Boolean = false
) {
    private val initMutex = Mutex()
    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    val conversations: Flow<List<Conversation>> = conversationDao.observeConversations()
        .map { list -> list.map { it.toDomain() } }
        .catch { emit(emptyList()) }

    val messages: Flow<List<ChatMessage>> = _activeConversationId
        .flatMapLatest { convId ->
            if (convId == null) flowOf(emptyList())
            else conversationDao.observeMessages(convId).map { list -> list.map { it.toDomain() } }
        }
        .catch { emit(emptyList()) }

    suspend fun ensureActiveConversation(): String = initMutex.withLock {
        val currentId = _activeConversationId.value
        if (currentId != null && conversationDao.getConversationById(currentId) != null) {
            return currentId
        }
        val existing = conversationDao.getAllConversations().firstOrNull()
        if (existing != null) {
            _activeConversationId.value = existing.id
            return existing.id
        }
        return createConversationInternal()
    }

    suspend fun createNewConversation(): String = initMutex.withLock {
        createConversationInternal()
    }

    suspend fun openConversation(conversationId: String) {
        if (conversationDao.getConversationById(conversationId) != null) {
            _activeConversationId.value = conversationId
        }
    }

    suspend fun deleteConversation(conversationId: String) = initMutex.withLock {
        conversationDao.deleteConversation(conversationId)
        if (_activeConversationId.value == conversationId) {
            val next = conversationDao.getAllConversations().firstOrNull()
            _activeConversationId.value = next?.id ?: createConversationInternal()
        }
    }

    suspend fun sendMessage(text: String, settings: AppSettings): Result<SendMessageOutcome> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Message cannot be empty."))
        }

        val convId = ensureActiveConversation()
        val now = System.currentTimeMillis()

        val existingMessages = conversationDao.getMessages(convId).map { it.toDomain() }
        val isFirstUserMessage = existingMessages.none { it.sender == MessageSender.USER }

        val userMessage = ChatMessage(
            conversationId = convId,
            content = cleaned,
            sender = MessageSender.USER,
            createdAt = now
        )
        conversationDao.insertMessage(MessageEntity.fromDomain(userMessage))

        if (isFirstUserMessage) {
            val autoTitle = cleaned.take(42).let { if (cleaned.length > 42) "$it..." else it }
            conversationDao.updateConversationTitle(convId, autoTitle, now)
        } else {
            conversationDao.touchConversation(convId, now)
        }

        var memoryNotice: String? = null
        var autoSavedId: String? = null
        when (val extracted = memoryExtractor.analyzeUserMessage(cleaned)) {
            is ExtractionResult.BlockedSensitive -> memoryNotice = extracted.reason
            is ExtractionResult.ForgetRequest -> {
                val removed = memoryManager.forgetMatching(extracted.targetQuery)
                memoryNotice = if (removed > 0) "Forgot $removed matching memory item(s)."
                else "No matching memory found for \"${extracted.targetQuery}\"."
            }
            is ExtractionResult.Candidate -> {
                val saveRes = memoryManager.saveMemory(
                    content = extracted.content,
                    category = extracted.category,
                    importance = extracted.importance,
                    sourceConversationId = convId,
                    tags = extracted.tags
                )
                if (saveRes.outcome == SaveOutcome.CREATED || saveRes.outcome == SaveOutcome.UPDATED_EXISTING) {
                    memoryNotice = "Memory saved (${extracted.category.displayName}): ${extracted.content}"
                    autoSavedId = saveRes.memory?.id
                }
            }
            ExtractionResult.None -> Unit
        }

        val relevantMemories: List<MemoryItem> = if (injectMemoryIntoPrompt) {
            memoryManager.retrieveRelevantContext(cleaned, maxItems = 6)
        } else {
            emptyList()
        }

        val fullHistory = conversationDao.getMessages(convId).map { it.toDomain() }
        val aiRequest = AIRequest(
            conversation = fullHistory,
            settings = settings,
            memoryContext = relevantMemories
        )

        val result = try {
            aiProvider.generateReply(aiRequest)
        } catch (ce: CancellationException) {
            throw ce
        }

        return result.fold(
            onSuccess = { aiResponse ->
                val aiMessage = ChatMessage(
                    conversationId = convId,
                    content = aiResponse.text,
                    sender = MessageSender.AI,
                    createdAt = System.currentTimeMillis()
                )
                conversationDao.insertMessage(MessageEntity.fromDomain(aiMessage))
                conversationDao.touchConversation(convId, aiMessage.createdAt)
                Result.success(
                    SendMessageOutcome(
                        aiMessage = aiMessage,
                        memoryNotice = memoryNotice,
                        autoSavedMemoryId = autoSavedId,
                        fallbackNotice = aiResponse.fallbackReason
                    )
                )
            },
            onFailure = { error ->
                val errorText = error.localizedMessage ?: "Unable to reach AI provider."
                val errorMsg = ChatMessage(
                    conversationId = convId,
                    content = errorText,
                    sender = MessageSender.AI,
                    createdAt = System.currentTimeMillis(),
                    isError = true
                )
                conversationDao.insertMessage(MessageEntity.fromDomain(errorMsg))
                Result.failure(error)
            }
        )
    }

    suspend fun clearCurrentConversation() {
        val convId = ensureActiveConversation()
        conversationDao.clearMessages(convId)
        insertWelcomeMessage(convId)
    }

    private suspend fun createConversationInternal(): String {
        val conversation = Conversation(title = "New Conversation")
        conversationDao.upsertConversation(ConversationEntity.fromDomain(conversation))
        insertWelcomeMessage(conversation.id)
        _activeConversationId.value = conversation.id
        return conversation.id
    }

    private suspend fun insertWelcomeMessage(conversationId: String) {
        val welcome = ChatMessage(
            conversationId = conversationId,
            content = "Welcome to ZENITH. Type a message or tap the microphone to talk.",
            sender = MessageSender.AI
        )
        conversationDao.insertMessage(MessageEntity.fromDomain(welcome))
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/di/ZenithContainer.kt"
package com.zenith.assistant.di

import android.content.Context
import com.zenith.assistant.ai.AIGatewayManager
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.data.local.ZenithDatabase
import com.zenith.assistant.memory.MemoryExtractor
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.security.AndroidKeystoreApiKeyVault
import com.zenith.assistant.speech.SpeechRecognitionManager
import com.zenith.assistant.speech.TextToSpeechManager

class ZenithContainer(appContext: Context) {
    val database = ZenithDatabase.getInstance(appContext)
    val settingsRepository = SettingsRepository(appContext)
    val apiKeyVault = AndroidKeystoreApiKeyVault(appContext)
    val providerRepository = ProviderRepository(database.providerProfileDao(), apiKeyVault)
    val aiGatewayManager = AIGatewayManager(providerRepository)

    val memoryExtractor = MemoryExtractor()
    val memoryManager = MemoryManager(database.memoryDao(), memoryExtractor)

    val chatRepository = ChatRepository(
        aiProvider = aiGatewayManager,
        conversationDao = database.conversationDao(),
        memoryManager = memoryManager,
        memoryExtractor = memoryExtractor,
        injectMemoryIntoPrompt = false
    )

    val speechRecognitionManager = SpeechRecognitionManager(appContext)
    val textToSpeechManager = TextToSpeechManager(appContext)

    fun release() {
        speechRecognitionManager.destroy()
        textToSpeechManager.shutdown()
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/viewmodel/HomeViewModel.kt"
package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ProviderProtocol
import com.zenith.assistant.domain.model.VoiceOrbState
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalTime

data class HomeUiState(
    val greeting: String = "Welcome back",
    val aiStatusText: String = "Offline • Mock Mode",
    val orbState: VoiceOrbState = VoiceOrbState.IDLE,
    val memoryCount: Int = 0,
    val settings: AppSettings = AppSettings()
)

class HomeViewModel(
    settingsRepository: SettingsRepository,
    private val providerRepository: ProviderRepository,
    memoryManager: MemoryManager,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    init {
        viewModelScope.launch { providerRepository.ensureSeeded() }
    }

    val uiState: StateFlow<HomeUiState> = combine(
        settingsRepository.settingsFlow,
        providerRepository.profilesFlow,
        ttsManager.isSpeaking,
        memoryManager.observeMemoryCount()
    ) { settings, profiles, isSpeaking, memCount ->
        val enabled = profiles.filter { it.enabled }
        val active = enabled.firstOrNull { it.id == settings.activeProviderId }
            ?: enabled.firstOrNull { it.isDefault }
            ?: enabled.firstOrNull()

        val statusLabel = when {
            active == null -> "No Provider Enabled"
            active.providerType.protocol == ProviderProtocol.MOCK_OFFLINE -> "Offline • Mock Mode"
            else -> "${active.displayName} • ${active.modelName.ifBlank { "No Model" }}"
        }

        HomeUiState(
            greeting = computeGreeting(),
            aiStatusText = statusLabel,
            orbState = if (isSpeaking) VoiceOrbState.SPEAKING else VoiceOrbState.IDLE,
            memoryCount = memCount,
            settings = settings
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(greeting = computeGreeting())
    )

    fun speakQuickTest() {
        val current = uiState.value.settings
        ttsManager.speak(
            text = "ZENITH voice engine is online and ready to assist you.",
            languageTag = current.voiceLanguage.localeTag,
            speechRate = current.ttsSpeechRate
        )
    }

    private fun computeGreeting(): String {
        return when (LocalTime.now().hour) {
            in 5..11 -> "Good Morning"
            in 12..16 -> "Good Afternoon"
            in 17..21 -> "Good Evening"
            else -> "Late Night Focus"
        }
    }
}
EOF
cat << 'EOF' > "$BASE_PKG/viewmodel/ChatViewModel.kt"
package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.Conversation
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.speech.SpeechRecognitionManager
import com.zenith.assistant.speech.SpeechRecognitionState
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val activeConversationId: String? = null,
    val activeProviderLabel: String = "Mock / Offline",
    val inputText: String = "",
    val isLoading: Boolean = false,
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val errorMessage: String? = null,
    val memoryNotice: String? = null,
    val lastAutoSavedMemoryId: String? = null,
    val settings: AppSettings = AppSettings()
)

class ChatViewModel(
    private val chatRepository: ChatRepository,
    private val providerRepository: ProviderRepository,
    private val memoryManager: MemoryManager,
    settingsRepository: SettingsRepository,
    private val speechManager: SpeechRecognitionManager,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    private val inputText = MutableStateFlow("")
    private val isLoading = MutableStateFlow(false)
    private val localError = MutableStateFlow<String?>(null)
    private val memoryNotice = MutableStateFlow<String?>(null)
    private val lastAutoSavedMemoryId = MutableStateFlow<String?>(null)
    private var activeSendJob: Job? = null

    init {
        viewModelScope.launch {
            providerRepository.ensureSeeded()
            chatRepository.ensureActiveConversation()
        }
    }

    val uiState: StateFlow<ChatUiState> = combine(
        chatRepository.messages,
        chatRepository.conversations,
        chatRepository.activeConversationId,
        providerRepository.profilesFlow,
        inputText,
        isLoading,
        speechManager.state,
        ttsManager.isSpeaking,
        settingsRepository.settingsFlow,
        localError,
        memoryNotice,
        lastAutoSavedMemoryId
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val messages = values[0] as List<ChatMessage>
        @Suppress("UNCHECKED_CAST")
        val conversations = values[1] as List<Conversation>
        val activeConvId = values[2] as String?
        @Suppress("UNCHECKED_CAST")
        val profiles = values[3] as List<ProviderProfile>
        val text = values[4] as String
        val loading = values[5] as Boolean
        val speechState = values[6] as SpeechRecognitionState
        val speaking = values[7] as Boolean
        val settings = values[8] as AppSettings
        val error = values[9] as String?
        val notice = values[10] as String?
        val savedId = values[11] as String?

        val enabled = profiles.filter { it.enabled }
        val active = enabled.firstOrNull { it.id == settings.activeProviderId }
            ?: enabled.firstOrNull { it.isDefault }
            ?: enabled.firstOrNull()
        val providerLabel = if (active == null) {
            "No Active Provider"
        } else {
            "${active.displayName} • ${active.modelName.ifBlank { "No Model" }}"
        }

        ChatUiState(
            messages = messages,
            conversations = conversations,
            activeConversationId = activeConvId,
            activeProviderLabel = providerLabel,
            inputText = text,
            isLoading = loading,
            isListening = speechState.isListening,
            isSpeaking = speaking,
            errorMessage = error ?: speechState.errorMessage,
            memoryNotice = notice,
            lastAutoSavedMemoryId = savedId,
            settings = settings
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ChatUiState()
    )

    fun onInputChange(newText: String) {
        inputText.value = newText
        if (localError.value != null) localError.value = null
    }

    fun sendMessage() {
        val text = inputText.value.trim()
        if (text.isEmpty() || isLoading.value) return

        inputText.value = ""
        localError.value = null
        isLoading.value = true

        activeSendJob = viewModelScope.launch {
            try {
                val result = chatRepository.sendMessage(text, uiState.value.settings)
                result.fold(
                    onSuccess = { outcome ->
                        val notice = listOfNotNull(outcome.fallbackNotice, outcome.memoryNotice).joinToString(" | ")
                        if (notice.isNotBlank()) {
                            memoryNotice.value = notice
                            lastAutoSavedMemoryId.value = outcome.autoSavedMemoryId
                        }
                    },
                    onFailure = { err ->
                        localError.value = err.localizedMessage ?: "Failed to get a response."
                    }
                )
            } catch (_: CancellationException) {
                localError.value = "Request cancelled."
            } finally {
                isLoading.value = false
                activeSendJob = null
            }
        }
    }

    fun cancelGeneration() {
        activeSendJob?.cancel()
        activeSendJob = null
        isLoading.value = false
    }

    fun saveMessageToMemory(content: String) {
        viewModelScope.launch {
            val res = memoryManager.saveMemory(
                content = content,
                category = MemoryCategory.IMPORTANT_FACT,
                importance = 4,
                sourceConversationId = uiState.value.activeConversationId
            )
            memoryNotice.value = res.message
            lastAutoSavedMemoryId.value = res.memory?.id
        }
    }

    fun undoLastAutoSavedMemory() {
        val id = lastAutoSavedMemoryId.value ?: return
        viewModelScope.launch {
            memoryManager.deleteMemory(id)
            memoryNotice.value = "Removed from Memory Vault."
            lastAutoSavedMemoryId.value = null
        }
    }

    fun dismissMemoryNotice() {
        memoryNotice.value = null
        lastAutoSavedMemoryId.value = null
    }

    fun startNewConversation() {
        cancelGeneration()
        viewModelScope.launch {
            ttsManager.stop()
            chatRepository.createNewConversation()
        }
    }

    fun openConversation(conversationId: String) {
        cancelGeneration()
        viewModelScope.launch {
            ttsManager.stop()
            chatRepository.openConversation(conversationId)
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch { chatRepository.deleteConversation(conversationId) }
    }

    fun startVoiceInput() {
        val languageTag = uiState.value.settings.voiceLanguage.localeTag
        speechManager.startListening(languageTag) { spokenText -> inputText.value = spokenText }
    }

    fun stopVoiceInput() = speechManager.stopListening()

    fun speakMessage(text: String) {
        val settings = uiState.value.settings
        ttsManager.speak(text, settings.voiceLanguage.localeTag, settings.ttsSpeechRate)
    }

    fun stopSpeaking() = ttsManager.stop()

    fun clearConversation() {
        cancelGeneration()
        viewModelScope.launch {
            ttsManager.stop()
            chatRepository.clearCurrentConversation()
            localError.value = null
        }
    }

    fun dismissError() {
        localError.value = null
        speechManager.clearError()
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/viewmodel/SettingsViewModel.kt"
package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.ai.AIGatewayManager
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

data class ProviderFormState(
    val editingProfileId: String? = null,
    val providerType: ProviderType = ProviderType.DEEPSEEK,
    val displayName: String = ProviderType.DEEPSEEK.displayName,
    val baseUrl: String = ProviderType.DEEPSEEK.defaultBaseUrl,
    val endpointPath: String = ProviderType.DEEPSEEK.defaultEndpointPath,
    val modelName: String = ProviderType.DEEPSEEK.defaultModel,
    val newApiKey: String = "",
    val authMethod: AuthMethod = ProviderType.DEEPSEEK.defaultAuthMethod,
    val authHeaderOrParamName: String = ProviderType.DEEPSEEK.defaultAuthHeaderName,
    val customHeadersJson: String = "{}",
    val customConfigJson: String = "{\"temperature\":0.65,\"max_tokens\":1024}"
)

data class GatewaySettingsUiState(
    val settings: AppSettings = AppSettings(),
    val profiles: List<ProviderProfile> = emptyList(),
    val maskedKeys: Map<String, String> = emptyMap(),
    val form: ProviderFormState = ProviderFormState(),
    val testingProfileId: String? = null,
    val fetchingModels: Boolean = false,
    val discoveredModels: List<String> = emptyList(),
    val statusBanner: String? = null
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val providerRepository: ProviderRepository,
    private val gatewayManager: AIGatewayManager,
    private val ttsManager: TextToSpeechManager
) : ViewModel() {

    private val formState = MutableStateFlow(ProviderFormState())
    private val testingProfileId = MutableStateFlow<String?>(null)
    private val fetchingModels = MutableStateFlow(false)
    private val discoveredModels = MutableStateFlow<List<String>>(emptyList())
    private val statusBanner = MutableStateFlow<String?>(null)
    private val keyRefreshTick = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            val seeded = providerRepository.ensureSeeded()
            settingsRepository.updateSettings { current ->
                if (current.activeProviderId.isBlank() && seeded.isNotEmpty()) {
                    current.copy(activeProviderId = seeded.first().id)
                } else current
            }
        }
    }

    val uiState: StateFlow<GatewaySettingsUiState> = combine(
        settingsRepository.settingsFlow,
        providerRepository.profilesFlow,
        formState,
        testingProfileId,
        fetchingModels,
        discoveredModels,
        statusBanner,
        keyRefreshTick
    ) { values ->
        val settings = values[0] as AppSettings
        @Suppress("UNCHECKED_CAST")
        val profiles = values[1] as List<ProviderProfile>
        val form = values[2] as ProviderFormState
        val testingId = values[3] as String?
        val fetching = values[4] as Boolean
        @Suppress("UNCHECKED_CAST")
        val models = values[5] as List<String>
        val banner = values[6] as String?

        val maskedMap = profiles.associate { it.id to providerRepository.getMaskedKey(it.id) }
        GatewaySettingsUiState(
            settings = settings,
            profiles = profiles,
            maskedKeys = maskedMap,
            form = form,
            testingProfileId = testingId,
            fetchingModels = fetching,
            discoveredModels = models,
            statusBanner = banner
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GatewaySettingsUiState()
    )

    fun setConnectionMode(mode: ConnectionMode) {
        updateSettings { it.copy(connectionMode = mode) }
        if (mode == ConnectionMode.CLOUDFLARE_GATEWAY && formState.value.editingProfileId == null) {
            formState.value = formState.value.copy(
                baseUrl = "https://gateway.ai.cloudflare.com/v1/{account_id}/{gateway_id}/compat",
                endpointPath = "/chat/completions"
            )
        } else if (mode == ConnectionMode.DIRECT_API && formState.value.editingProfileId == null) {
            val type = formState.value.providerType
            formState.value = formState.value.copy(
                baseUrl = type.defaultBaseUrl,
                endpointPath = type.defaultEndpointPath
            )
        }
    }

    fun setFallbackEnabled(enabled: Boolean) {
        updateSettings { it.copy(fallbackEnabled = enabled) }
    }

    fun selectProviderType(type: ProviderType) {
        val current = formState.value
        val isCloudflare = uiState.value.settings.connectionMode == ConnectionMode.CLOUDFLARE_GATEWAY
        discoveredModels.value = emptyList()
        formState.value = current.copy(
            providerType = type,
            displayName = if (current.editingProfileId == null) type.displayName else current.displayName,
            baseUrl = if (isCloudflare && type != ProviderType.MOCK) {
                "https://gateway.ai.cloudflare.com/v1/{account_id}/{gateway_id}/compat"
            } else type.defaultBaseUrl,
            endpointPath = if (isCloudflare && type != ProviderType.MOCK) "/chat/completions" else type.defaultEndpointPath,
            modelName = type.defaultModel,
            authMethod = type.defaultAuthMethod,
            authHeaderOrParamName = type.defaultAuthHeaderName
        )
    }

    fun updateForm(transform: (ProviderFormState) -> ProviderFormState) {
        formState.value = transform(formState.value)
    }

    fun selectAuthMethod(method: AuthMethod) {
        formState.value = formState.value.copy(
            authMethod = method,
            authHeaderOrParamName = method.defaultParamName
        )
    }

    fun startEditing(profile: ProviderProfile) {
        discoveredModels.value = emptyList()
        updateSettings { it.copy(connectionMode = profile.connectionMode) }
        formState.value = ProviderFormState(
            editingProfileId = profile.id,
            providerType = profile.providerType,
            displayName = profile.displayName,
            baseUrl = profile.baseUrl,
            endpointPath = profile.endpointPath,
            modelName = profile.modelName,
            newApiKey = "", // Blank preserves existing encrypted key
            authMethod = profile.authMethod,
            authHeaderOrParamName = profile.authHeaderOrParamName,
            customHeadersJson = profile.customHeadersJson,
            customConfigJson = profile.customConfigJson
        )
        statusBanner.value = "Editing '${profile.displayName}'. Leave API key blank to keep saved key."
    }

    fun cancelEditing() {
        discoveredModels.value = emptyList()
        formState.value = ProviderFormState()
    }

    fun saveProviderProfile() {
        val form = formState.value
        val mode = uiState.value.settings.connectionMode
        viewModelScope.launch {
            val existing = form.editingProfileId?.let { providerRepository.getProfileById(it) }
            val profile = ProviderProfile(
                id = existing?.id ?: UUID.randomUUID().toString(),
                displayName = form.displayName.trim().ifEmpty { form.providerType.displayName },
                providerType = form.providerType,
                connectionMode = mode,
                baseUrl = form.baseUrl.trim(),
                endpointPath = form.endpointPath.trim(),
                modelName = form.modelName.trim(),
                authMethod = form.authMethod,
                authHeaderOrParamName = form.authHeaderOrParamName.trim(),
                customHeadersJson = form.customHeadersJson.trim().ifEmpty { "{}" },
                customConfigJson = form.customConfigJson.trim().ifEmpty { "{}" },
                enabled = existing?.enabled ?: true,
                isDefault = existing?.isDefault ?: false,
                fallbackPriority = existing?.fallbackPriority ?: 0
            )
            val saved = providerRepository.saveProfile(profile, form.newApiKey)
            keyRefreshTick.value++
            formState.value = ProviderFormState()
            discoveredModels.value = emptyList()
            statusBanner.value = "Saved '${saved.displayName}'. Tap TEST to verify connection."
        }
    }

    fun useNow(profileId: String) {
        viewModelScope.launch {
            providerRepository.setEnabled(profileId, true)
            updateSettings { it.copy(activeProviderId = profileId) }
            val name = providerRepository.getProfileById(profileId)?.displayName ?: "Provider"
            statusBanner.value = "Active AI provider switched to '$name'."
        }
    }

    fun testProfile(profileId: String) {
        if (testingProfileId.value != null) return
        testingProfileId.value = profileId
        viewModelScope.launch {
            val result = gatewayManager.testProfile(profileId)
            testingProfileId.value = null
            statusBanner.value = "${result.status.label}: ${result.message}"
        }
    }

    fun fetchModelsForForm() {
        if (fetchingModels.value) return
        val form = formState.value
        fetchingModels.value = true
        viewModelScope.launch {
            val tempProfile = ProviderProfile(
                id = form.editingProfileId ?: "temp",
                displayName = form.displayName,
                providerType = form.providerType,
                connectionMode = uiState.value.settings.connectionMode,
                baseUrl = form.baseUrl,
                endpointPath = form.endpointPath,
                modelName = form.modelName,
                authMethod = form.authMethod,
                authHeaderOrParamName = form.authHeaderOrParamName,
                customHeadersJson = form.customHeadersJson,
                customConfigJson = form.customConfigJson
            )
            val res = gatewayManager.fetchModelsForProfile(tempProfile, form.newApiKey)
            fetchingModels.value = false
            res.fold(
                onSuccess = { models ->
                    discoveredModels.value = models
                    statusBanner.value = "Found ${models.size} models. Tap one to select or keep custom name."
                },
                onFailure = { err ->
                    statusBanner.value = "Model list unavailable (${err.localizedMessage}). Enter model name manually."
                }
            )
        }
    }

    fun toggleEnabled(profile: ProviderProfile) {
        viewModelScope.launch {
            providerRepository.setEnabled(profile.id, !profile.enabled)
        }
    }

    fun setDefault(profileId: String) {
        viewModelScope.launch {
            providerRepository.setDefaultProfile(profileId)
            statusBanner.value = "Default provider updated."
        }
    }

    fun toggleFallback(profileId: String) {
        viewModelScope.launch {
            providerRepository.toggleFallback(profileId)
        }
    }

    fun deleteApiKey(profileId: String) {
        viewModelScope.launch {
            providerRepository.deleteApiKey(profileId)
            keyRefreshTick.value++
            statusBanner.value = "Encrypted API key removed."
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            providerRepository.deleteProfile(profileId)
            keyRefreshTick.value++
            val remaining = providerRepository.ensureSeeded()
            if (uiState.value.settings.activeProviderId == profileId && remaining.isNotEmpty()) {
                updateSettings { it.copy(activeProviderId = remaining.first().id) }
            }
            if (formState.value.editingProfileId == profileId) {
                formState.value = ProviderFormState()
            }
            statusBanner.value = "Provider profile deleted."
        }
    }

    fun dismissBanner() {
        statusBanner.value = null
    }

    fun setVoiceLanguage(language: VoiceLanguage) = updateSettings { it.copy(voiceLanguage = language) }
    fun setTtsSpeechRate(rate: Float) = updateSettings { it.copy(ttsSpeechRate = rate) }
    fun setThemeStyle(style: ZenithThemeStyle) = updateSettings { it.copy(themeStyle = style) }

    fun testTtsVoice() {
        val current = uiState.value.settings
        val sample = when (current.voiceLanguage) {
            VoiceLanguage.ENGLISH_US -> "ZENITH voice calibration complete. Ready for your command."
            VoiceLanguage.HINDI_IN -> "नमस्ते, मैं ज़ेनिथ हूँ। आपकी सहायता के लिए तैयार हूँ।"
            VoiceLanguage.URDU_PK -> "السلام علیکم، میں زینتھ ہوں۔ آپ کی مدد کے لیے تیار ہوں۔"
        }
        ttsManager.speak(sample, current.voiceLanguage.localeTag, current.ttsSpeechRate)
    }

    private fun updateSettings(block: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.updateSettings(block) }
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/viewmodel/ZenithViewModelFactory.kt"
package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.zenith.assistant.di.ZenithContainer

class ZenithViewModelFactory(
    private val container: ZenithContainer
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(HomeViewModel::class.java) ->
                HomeViewModel(
                    container.settingsRepository,
                    container.providerRepository,
                    container.memoryManager,
                    container.textToSpeechManager
                ) as T
            modelClass.isAssignableFrom(ChatViewModel::class.java) ->
                ChatViewModel(
                    container.chatRepository,
                    container.providerRepository,
                    container.memoryManager,
                    container.settingsRepository,
                    container.speechRecognitionManager,
                    container.textToSpeechManager
                ) as T
            modelClass.isAssignableFrom(VoiceViewModel::class.java) ->
                VoiceViewModel(
                    container.chatRepository,
                    container.settingsRepository,
                    container.speechRecognitionManager,
                    container.textToSpeechManager
                ) as T
            modelClass.isAssignableFrom(MemoryViewModel::class.java) ->
                MemoryViewModel(container.memoryManager) as T
            modelClass.isAssignableFrom(SettingsViewModel::class.java) ->
                SettingsViewModel(
                    container.settingsRepository,
                    container.providerRepository,
                    container.aiGatewayManager,
                    container.textToSpeechManager
                ) as T
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
EOF

cat << 'EOF' > "$BASE_PKG/ui/screens/ChatScreen.kt"
package com.zenith.assistant.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MessageSender
import com.zenith.assistant.viewmodel.ChatViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val context = LocalContext.current
    var showHistorySheet by remember { mutableStateOf(false) }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startVoiceInput()
    }

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Conversation History", style = MaterialTheme.typography.titleMedium)
                    TextButton(
                        onClick = {
                            viewModel.startNewConversation()
                            showHistorySheet = false
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("New Chat")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(state.conversations, key = { it.id }) { conv ->
                        val isActive = conv.id == state.activeConversationId
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.openConversation(conv.id)
                                    showHistorySheet = false
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = conv.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { viewModel.deleteConversation(conv.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete conversation",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("ZENITH Chat", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = state.activeProviderLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showHistorySheet = true }) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "Conversation History",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (state.isSpeaking) {
                        IconButton(onClick = viewModel::stopSpeaking) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = "Stop Speaking",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    IconButton(onClick = viewModel::clearConversation) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Clear Conversation")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            if (state.memoryNotice != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = state.memoryNotice.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.lastAutoSavedMemoryId != null) {
                            TextButton(onClick = viewModel::undoLastAutoSavedMemory) {
                                Text("Undo", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        TextButton(onClick = viewModel::dismissMemoryNotice) { Text("OK") }
                    }
                }
            }

            if (state.errorMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = state.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = viewModel::dismissError) {
                            Text("Dismiss", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(state.messages, key = { it.id }) { message ->
                    ChatBubble(
                        message = message,
                        onSpeakClick = { viewModel.speakMessage(message.content) },
                        onSaveMemoryClick = { viewModel.saveMessageToMemory(message.content) }
                    )
                }

                if (state.isLoading) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "ZENITH is thinking...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            TextButton(onClick = viewModel::cancelGeneration) {
                                Text("Cancel", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        if (state.isListening) {
                            viewModel.stopVoiceInput()
                        } else {
                            val hasPermission = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPermission) viewModel.startVoiceInput()
                            else audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (state.isListening) MaterialTheme.colorScheme.error.copy(alpha = 0.25f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                ) {
                    Icon(
                        imageVector = if (state.isListening) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = "Voice Input",
                        tint = if (state.isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                OutlinedTextField(
                    value = state.inputText,
                    onValueChange = viewModel::onInputChange,
                    placeholder = { Text(if (state.isListening) "Listening..." else "Message ZENITH...") },
                    singleLine = false,
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                    ),
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(8.dp))

                if (state.isLoading) {
                    IconButton(
                        onClick = viewModel::cancelGeneration,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error.copy(alpha = 0.2f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = "Cancel Request",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    IconButton(
                        onClick = viewModel::sendMessage,
                        enabled = state.inputText.isNotBlank(),
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(
                                if (state.inputText.isNotBlank()) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send",
                            tint = if (state.inputText.isNotBlank()) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    onSpeakClick: () -> Unit,
    onSaveMemoryClick: () -> Unit
) {
    val isUser = message.sender == MessageSender.USER
    val bubbleColor = when {
        message.isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.18f)
        isUser -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        message.isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
        isUser -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            color = bubbleColor,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .border(1.dp, borderColor, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (message.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = message.timestamp, style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!message.isError) {
                            IconButton(onClick = onSaveMemoryClick, modifier = Modifier.size(26.dp)) {
                                Icon(
                                    imageVector = Icons.Default.BookmarkAdd,
                                    contentDescription = "Save to Memory Vault",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        if (!isUser && !message.isError) {
                            Spacer(modifier = Modifier.width(4.dp))
                            IconButton(onClick = onSpeakClick, modifier = Modifier.size(26.dp)) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Speak Response",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
EOF
cat << 'EOF' > "$BASE_PKG/ui/screens/SettingsScreen.kt"
package com.zenith.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.ai.UrlBuilder
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import com.zenith.assistant.ui.components.GlassCard
import com.zenith.assistant.viewmodel.SettingsViewModel
import java.util.Locale

private val StatusGreen = Color(0xFF1EE6A8)
private val StatusAmber = Color(0xFFFFB74D)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val form = state.form
    val primary = MaterialTheme.colorScheme.primary

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("AI API & Gateway Settings", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Status Banner
            if (state.statusBanner != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = primary.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, primary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = state.statusBanner.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = primary,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = viewModel::dismissBanner) { Text("OK") }
                    }
                }
            }

            // 1. AI CONNECTION ARCHITECTURE CARD (Exact Screenshot Layout)
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "AI CONNECTION ARCHITECTURE • ${state.settings.connectionMode.badgeLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = primary
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ArchitectureModeButton(
                        label = ConnectionMode.CLOUDFLARE_GATEWAY.displayName,
                        selected = state.settings.connectionMode == ConnectionMode.CLOUDFLARE_GATEWAY,
                        onClick = { viewModel.setConnectionMode(ConnectionMode.CLOUDFLARE_GATEWAY) },
                        modifier = Modifier.weight(1f)
                    )
                    ArchitectureModeButton(
                        label = ConnectionMode.DIRECT_API.displayName,
                        selected = state.settings.connectionMode == ConnectionMode.DIRECT_API,
                        onClick = { viewModel.setConnectionMode(ConnectionMode.DIRECT_API) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Explicit Fallback Routing", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "If primary fails (timeout/5xx/rate limit), try enabled Fallback profiles and notify you.",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Switch(
                        checked = state.settings.fallbackEnabled,
                        onCheckedChange = viewModel::setFallbackEnabled
                    )
                }
            }

            // 2. ADD / EDIT AI PROVIDER FORM CARD
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (form.editingProfileId != null) "EDIT AI PROVIDER" else "ADD AI PROVIDER",
                        style = MaterialTheme.typography.labelMedium,
                        color = primary
                    )
                    if (form.editingProfileId != null) {
                        TextButton(onClick = viewModel::cancelEditing) { Text("Cancel Edit") }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))

                // Horizontal scrollable row of all 13 providers
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProviderType.entries.forEach { type ->
                        val selected = form.providerType == type
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, if (selected) primary else primary.copy(alpha = 0.15f)),
                            modifier = Modifier.clickable { viewModel.selectProviderType(type) }
                        ) {
                            Text(
                                text = type.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                GatewayInputField(
                    label = "PROVIDER NAME",
                    value = form.displayName,
                    onValueChange = { v -> viewModel.updateForm { it.copy(displayName = v) } }
                )

                GatewayInputField(
                    label = "API BASE URL (HTTPS)",
                    value = form.baseUrl,
                    onValueChange = { v -> viewModel.updateForm { it.copy(baseUrl = v) } }
                )

                if (UrlBuilder.isInsecureHttp(form.baseUrl)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = StatusAmber, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Warning: HTTP is unencrypted. Use HTTPS whenever possible.",
                            style = MaterialTheme.typography.labelMedium,
                            color = StatusAmber
                        )
                    }
                }

                GatewayInputField(
                    label = "API ENDPOINT PATH",
                    value = form.endpointPath,
                    onValueChange = { v -> viewModel.updateForm { it.copy(endpointPath = v) } }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        GatewayInputField(
                            label = "MODEL NAME (CUSTOMIZABLE)",
                            value = form.modelName,
                            onValueChange = { v -> viewModel.updateForm { it.copy(modelName = v) } }
                        )
                    }
                    OutlinedButton(
                        onClick = viewModel::fetchModelsForForm,
                        enabled = !state.fetchingModels && form.providerType != ProviderType.MOCK,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp),
                        modifier = Modifier.padding(bottom = 10.dp)
                    ) {
                        if (state.fetchingModels) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.CloudDownload, contentDescription = "Fetch Models", modifier = Modifier.size(18.dp))
                        }
                    }
                }

                if (state.discoveredModels.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.discoveredModels.take(20).forEach { modelId ->
                            FilterChip(
                                selected = form.modelName == modelId,
                                onClick = { viewModel.updateForm { it.copy(modelName = modelId) } },
                                label = { Text(modelId, maxLines = 1) }
                            )
                        }
                    }
                }

                GatewayInputField(
                    label = "NEW API KEY (LEAVE BLANK TO KEEP SAVED KEY)",
                    value = form.newApiKey,
                    onValueChange = { v -> viewModel.updateForm { it.copy(newApiKey = v) } },
                    isSecret = true
                )

                // Auth Method Chips (Matches Screenshot)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AuthMethod.entries.forEach { method ->
                        val selected = form.authMethod == method
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.secondary else Color.Transparent
                            ),
                            modifier = Modifier.clickable { viewModel.selectAuthMethod(method) }
                        ) {
                            Text(
                                text = method.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                if (form.authMethod != AuthMethod.NO_AUTH) {
                    GatewayInputField(
                        label = "AUTH HEADER / QUERY PARAM NAME",
                        value = form.authHeaderOrParamName,
                        onValueChange = { v -> viewModel.updateForm { it.copy(authHeaderOrParamName = v) } }
                    )
                }

                GatewayInputField(
                    label = "CUSTOM HEADERS (JSON)",
                    value = form.customHeadersJson,
                    onValueChange = { v -> viewModel.updateForm { it.copy(customHeadersJson = v) } }
                )

                GatewayInputField(
                    label = "CUSTOM CONFIG (JSON)",
                    value = form.customConfigJson,
                    onValueChange = { v -> viewModel.updateForm { it.copy(customConfigJson = v) } }
                )

                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = viewModel::saveProviderProfile,
                    border = BorderStroke(1.2.dp, primary),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text(
                        text = if (form.editingProfileId != null) "UPDATE PROVIDER" else "SAVE PROVIDER",
                        color = primary,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Security: API keys are encrypted with Android Keystore AES-256-GCM outside SQLite. For production apps, route traffic through your own backend proxy instead of storing keys on-device.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            // 3. SAVED PROVIDER PROFILE CARDS (Matches Screenshot)
            state.profiles.forEach { profile ->
                val isActive = profile.id == state.settings.activeProviderId
                val resolvedUrl = UrlBuilder.buildEndpointUrl(
                    profile.baseUrl,
                    profile.endpointPath,
                    profile.modelName
                ).getOrDefault(profile.baseUrl)
                val maskedKey = state.maskedKeys[profile.id] ?: "None"
                val isTesting = state.testingProfileId == profile.id

                SavedProviderCard(
                    profile = profile,
                    isActive = isActive,
                    resolvedEndpoint = resolvedUrl,
                    maskedKey = maskedKey,
                    isTesting = isTesting,
                    onUseNow = { viewModel.useNow(profile.id) },
                    onTest = { viewModel.testProfile(profile.id) },
                    onEdit = { viewModel.startEditing(profile) },
                    onToggleDisable = { viewModel.toggleEnabled(profile) },
                    onSetDefault = { viewModel.setDefault(profile.id) },
                    onToggleFallback = { viewModel.toggleFallback(profile.id) },
                    onDeleteKey = { viewModel.deleteApiKey(profile.id) },
                    onDeleteProfile = { viewModel.deleteProfile(profile.id) }
                )
            }

            // 4. VOICE & TTS SECTION (Preserved)
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "VOICE & SPEECH",
                    style = MaterialTheme.typography.labelMedium,
                    color = primary
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VoiceLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = state.settings.voiceLanguage == lang,
                            onClick = { viewModel.setVoiceLanguage(lang) },
                            label = { Text(lang.label) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("TTS Speech Rate", style = MaterialTheme.typography.bodyLarge)
                    Text(String.format(Locale.US, "%.2fx", state.settings.ttsSpeechRate), color = primary)
                }
                Slider(
                    value = state.settings.ttsSpeechRate,
                    onValueChange = viewModel::setTtsSpeechRate,
                    valueRange = 0.5f..2.0f
                )
                Button(onClick = viewModel::testTtsVoice) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Test Voice Output")
                }
            }

            // 5. VISUAL THEME SECTION (Preserved)
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("VISUAL THEME", style = MaterialTheme.typography.labelMedium, color = primary)
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ZenithThemeStyle.entries.forEach { style ->
                        FilterChip(
                            selected = state.settings.themeStyle == style,
                            onClick = { viewModel.setThemeStyle(style) },
                            label = { Text(style.displayName) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ArchitectureModeButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        modifier = modifier.height(42.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.2.dp, if (selected) primary else Color.Transparent)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun GatewayInputField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    isSecret: Boolean = false
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(4.dp))
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        visualTransformation = if (isSecret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
    )
}

@Composable
private fun SavedProviderCard(
    profile: ProviderProfile,
    isActive: Boolean,
    resolvedEndpoint: String,
    maskedKey: String,
    isTesting: Boolean,
    onUseNow: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onToggleDisable: () -> Unit,
    onSetDefault: () -> Unit,
    onToggleFallback: () -> Unit,
    onDeleteKey: () -> Unit,
    onDeleteProfile: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val statusColor = when {
        !profile.enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        profile.connectionStatus == ConnectionStatus.CONNECTED -> StatusGreen
        profile.connectionStatus == ConnectionStatus.UNTESTED -> StatusAmber
        else -> MaterialTheme.colorScheme.error
    }

    val titleSuffix = buildString {
        if (isActive) append(" [ACTIVE]")
        if (profile.isDefault) append(" • DEFAULT")
        if (profile.fallbackPriority > 0) append(" • FB#${profile.fallbackPriority}")
        if (!profile.enabled) append(" [DISABLED]")
    }

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = if (isActive) primary.copy(alpha = 0.7f) else primary.copy(alpha = 0.22f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${profile.displayName}$titleSuffix",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (isTesting) "TESTING..." else profile.connectionStatus.label,
                style = MaterialTheme.typography.labelMedium,
                color = statusColor,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "${profile.providerType.displayName} • ${profile.connectionMode.badgeLabel} • Model: ${profile.modelName.ifBlank { "None" }}",
            style = MaterialTheme.typography.labelMedium,
            color = primary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Endpoint: $resolvedEndpoint | Key: $maskedKey",
            style = MaterialTheme.typography.bodyMedium
        )
        if (!profile.lastStatusDetail.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = profile.lastStatusDetail,
                style = MaterialTheme.typography.labelMedium,
                color = statusColor
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Row 1 Action Pills: USE NOW | TEST | EDIT | DISABLE
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ActionPill("USE NOW", primary, onUseNow)
            ActionPill(if (isTesting) "..." else "TEST", MaterialTheme.colorScheme.secondary, onTest)
            ActionPill("EDIT", MaterialTheme.colorScheme.onSurface, onEdit)
            ActionPill(if (profile.enabled) "DISABLE" else "ENABLE", StatusAmber, onToggleDisable)
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Row 2 Action Pills: SET DEFAULT | FALLBACK | DEL KEY | DELETE
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ActionPill("SET DEFAULT", MaterialTheme.colorScheme.onSurfaceVariant, onSetDefault)
            ActionPill(
                if (profile.fallbackPriority > 0) "FB #${profile.fallbackPriority}" else "FALLBACK",
                if (profile.fallbackPriority > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                onToggleFallback
            )
            ActionPill("DEL KEY", StatusAmber, onDeleteKey)
            ActionPill("DELETE", MaterialTheme.colorScheme.error, onDeleteProfile)
        }
    }
}

@Composable
private fun ActionPill(
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}
EOF
cat << 'EOF' > "$TEST_PKG/MultiProviderGatewayTest.kt"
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
EOF

echo "Part 2 complete! All Multi-Provider AI Gateway files applied."
