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
