package com.zenith.assistant.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class ElevenLabsTtsClient(private val appContext: Context) {

    suspend fun synthesizeToFile(
        text: String,
        apiKey: String,
        voiceId: String,
        modelId: String = "eleven_multilingual_v2"
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanKey = apiKey.trim()
            val cleanVoice = voiceId.trim()
            require(cleanKey.isNotEmpty()) { "ElevenLabs API key is empty." }
            require(cleanVoice.isNotEmpty()) { "ElevenLabs Voice ID is empty." }

            val endpoint = URL("https://api.elevenlabs.io/v1/text-to-speech/$cleanVoice?output_format=mp3_44100_128")
            val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("xi-api-key", cleanKey)
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "audio/mpeg")
            }

            val body = JSONObject().apply {
                put("text", text.take(800))
                put("model_id", modelId.ifBlank { "eleven_multilingual_v2" })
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
                throw IllegalStateException("ElevenLabs HTTP $code: ${errBody.take(180)}")
            }

            val outFile = File(appContext.cacheDir, "zenith_elevenlabs_tts.mp3")
            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
            conn.disconnect()
            require(outFile.exists() && outFile.length() > 100L) { "Empty audio returned by ElevenLabs." }
            outFile
        }
    }
}
