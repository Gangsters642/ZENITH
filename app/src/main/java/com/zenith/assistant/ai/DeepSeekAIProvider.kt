package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.ChatMessage
import com.zenith.assistant.domain.model.MessageSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class DeepSeekAIProvider(
    private val client: OkHttpClient = defaultHttpClient(),
    private val contextBuilder: ConversationContextBuilder = ConversationContextBuilder()
) : AIProvider {

    override suspend fun generateReply(request: AIRequest): Result<AIResponse> =
        withContext(Dispatchers.IO) {
            val endpoint = DeepSeekUrlResolver.resolveChatCompletionsUrl(request.settings.apiEndpoint)
                .getOrElse { return@withContext Result.failure(it) }

            val model = request.settings.modelName.trim()
            if (model.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Model name is empty. Enter your DeepSeek model name in Settings.")
                )
            }

            val apiKey = request.settings.apiKey.trim()
            if (apiKey.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("DeepSeek API key is missing. Add your key in Settings.")
                )
            }

            val apiMessages = contextBuilder.buildMessages(
                conversation = request.conversation,
                memoryContext = request.memoryContext
            )

            val payload = buildRequestPayload(model = model, messages = apiMessages)
            executeChatCompletion(endpoint = endpoint, apiKey = apiKey, payload = payload)
        }

    override suspend fun testConnection(settings: AppSettings): Result<String> {
        val probeRequest = AIRequest(
            conversation = listOf(
                ChatMessage(
                    content = "Reply with exactly: ZENITH connection verified.",
                    sender = MessageSender.USER
                )
            ),
            settings = settings,
            memoryContext = emptyList()
        )
        return generateReply(probeRequest).map { response ->
            val modelLabel = response.modelUsed ?: settings.modelName.trim()
            "Connected ($modelLabel): ${response.text.take(80)}"
        }
    }

    internal fun buildRequestPayload(
        model: String,
        messages: List<ApiChatMessage>
    ): JSONObject {
        val messagesArray = JSONArray().apply {
            messages.forEach { msg ->
                put(
                    JSONObject().apply {
                        put("role", msg.role)
                        put("content", msg.content)
                    }
                )
            }
        }
        return JSONObject().apply {
            put("model", model)
            put("messages", messagesArray)
            put("stream", false)
        }
    }

    internal fun parseSuccessResponse(rawBody: String): Result<AIResponse> {
        if (rawBody.isBlank()) {
            return Result.failure(IOException("DeepSeek returned an empty response body."))
        }
        return try {
            val json = JSONObject(rawBody)
            val choices = json.optJSONArray("choices")
            val firstChoice = choices?.optJSONObject(0)
            val messageObj = firstChoice?.optJSONObject("message")
            val content = messageObj?.optString("content")?.trim()

            if (content.isNullOrEmpty()) {
                Result.failure(IOException("DeepSeek returned a response with no message text."))
            } else {
                Result.success(
                    AIResponse(
                        text = content,
                        modelUsed = json.optString("model").takeIf { it.isNotBlank() },
                        finishReason = firstChoice.optString("finish_reason").takeIf { it.isNotBlank() }
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(IOException("Unable to parse DeepSeek JSON response.", e))
        }
    }

    internal fun mapHttpError(statusCode: Int, rawBody: String, apiKey: String): IOException {
        val providerMsg = sanitizeErrorText(extractProviderErrorMessage(rawBody), apiKey)
        val friendly = when (statusCode) {
            400 -> "Bad request (HTTP 400). Check your model name or Base URL. $providerMsg"
            401, 403 -> "Authentication failed (HTTP $statusCode). Your DeepSeek API key appears invalid or unauthorized."
            404 -> "Endpoint or model not found (HTTP 404). Verify your Base URL and model name in Settings."
            429 -> "Rate limit or quota exceeded (HTTP 429). Please wait a moment and try again. $providerMsg"
            in 500..599 -> "DeepSeek server error (HTTP $statusCode). Please retry shortly."
            else -> "DeepSeek request failed (HTTP $statusCode): $providerMsg"
        }
        return IOException(friendly.trim())
    }

    private suspend fun executeChatCompletion(
        endpoint: String,
        apiKey: String,
        payload: JSONObject
    ): Result<AIResponse> {
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val httpRequest = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(mediaType))
            .build()

        return try {
            val (code, isSuccessful, body) = executeCancellable(httpRequest)
            if (!isSuccessful) {
                Result.failure(mapHttpError(code, body, apiKey))
            } else {
                parseSuccessResponse(body)
            }
        } catch (e: SocketTimeoutException) {
            Result.failure(IOException("Request timed out while waiting for DeepSeek. Check your connection and retry.", e))
        } catch (e: UnknownHostException) {
            Result.failure(IOException("Unable to reach the configured Base URL. Check internet access and Base URL spelling.", e))
        } catch (e: IOException) {
            val safeMsg = sanitizeErrorText(e.localizedMessage ?: "Network error", apiKey)
            Result.failure(IOException("Network error: $safeMsg", e))
        }
    }

    private suspend fun executeCancellable(request: Request): Triple<Int, Boolean, String> =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val bodyStr = res.body?.string().orEmpty()
                        if (continuation.isActive) {
                            continuation.resume(Triple(res.code, res.isSuccessful, bodyStr))
                        }
                    }
                }
            })
        }

    private fun extractProviderErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return try {
            val json = JSONObject(body)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: body.take(160)
        } catch (_: Exception) {
            body.take(160)
        }
    }

    private fun sanitizeErrorText(text: String, apiKey: String): String {
        if (apiKey.isBlank()) return text
        return text.replace(apiKey, "[REDACTED]")
    }

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
