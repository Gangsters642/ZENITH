package com.zenith.assistant.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ElevenLabsAudioResult(
    val file: File,
    val sizeBytes: Long
)

class ElevenLabsTtsClient(private val appContext: Context) {

    suspend fun synthesizeToFile(
        text: String,
        apiKey: String,
        voiceId: String,
        modelId: String = "eleven_multilingual_v2"
    ): Result<ElevenLabsAudioResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanKey = apiKey.trim()
            val cleanVoice = voiceId.trim()
            val cleanModel = modelId.trim().ifEmpty { "eleven_multilingual_v2" }
            require(cleanKey.isNotEmpty()) { "ElevenLabs API Key khali hai." }
            require(cleanVoice.isNotEmpty()) { "ElevenLabs Voice ID khali hai." }

            val endpoint = URL("https://api.elevenlabs.io/v1/text-to-speech/$cleanVoice?output_format=mp3_44100_128")
            val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("xi-api-key", cleanKey)
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "audio/mpeg")
            }

            val body = JSONObject().apply {
                put("text", text.take(800))
                put("model_id", cleanModel)
                put("voice_settings", JSONObject().apply {
                    put("stability", 0.45)
                    put("similarity_boost", 0.78)
                })
            }.toString()

            conn.outputStream.use { os ->
                os.write(body.toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = runCatching { conn.errorStream?.bufferedReader()?.readText().orEmpty() }.getOrDefault("")
                conn.disconnect()
                val detail = runCatching {
                    val j = JSONObject(errBody)
                    j.optJSONObject("detail")?.optString("message")
                        ?: j.optString("detail")
                        ?: errBody
                }.getOrDefault(errBody)
                throw IllegalStateException("ElevenLabs HTTP $code: ${detail.take(180)}")
            }

            val outFile = File(appContext.cacheDir, "zenith_el_${System.currentTimeMillis()}.mp3")
            // Clean older cached mp3s
            appContext.cacheDir.listFiles { f -> f.name.startsWith("zenith_el_") && f.name.endsWith(".mp3") }
                ?.forEach { runCatching { it.delete() } }

            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
            conn.disconnect()
            val bytes = outFile.length()
            require(outFile.exists() && bytes > 500L) { "ElevenLabs ne khali audio bheja ($bytes bytes)." }
            ElevenLabsAudioResult(outFile, bytes)
        }
    }
}
