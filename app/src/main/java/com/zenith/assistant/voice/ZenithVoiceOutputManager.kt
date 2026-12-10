package com.zenith.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.zenith.assistant.domain.model.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.UUID

class ZenithVoiceOutputManager(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val elevenLabs = ElevenLabsTtsClient(appContext)

    private var mediaPlayer: MediaPlayer? = null
    private var activeSpeakJob: Job? = null
    private var androidTts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingOnDone: (() -> Unit)? = null

    init {
        androidTts = TextToSpeech(appContext) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (ttsReady) {
                androidTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { fireDoneOnMain() }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { fireDoneOnMain() }
                    override fun onError(utteranceId: String?, errorCode: Int) { fireDoneOnMain() }
                })
            }
        }
    }

    /**
     * Strict test: NEVER falls back to Android TTS.
     * Either plays the exact ElevenLabs Voice ID audio or reports the exact API/MediaPlayer error.
     */
    fun testElevenLabsStrict(
        apiKey: String,
        voiceId: String,
        modelId: String,
        sampleText: String = "Assalam o Alaikum sir! Yeh aapki ElevenLabs voice hai, bilkul ready hai.",
        onResult: (Boolean, String) -> Unit
    ) {
        stopInternal()
        activeSpeakJob = scope.launch {
            val res = elevenLabs.synthesizeToFile(
                text = sampleText,
                apiKey = apiKey,
                voiceId = voiceId,
                modelId = modelId
            )
            res.fold(
                onSuccess = { audio ->
                    val kb = (audio.sizeBytes / 1024L).coerceAtLeast(1L)
                    playMp3(
                        file = audio.file,
                        onPlayError = { err -> onResult(false, "Audio play error: $err") },
                        onPlayStarted = { onResult(true, "ElevenLabs Voice chal rahi hai! (${kb} KB MP3)") }
                    )
                },
                onFailure = { err ->
                    onResult(false, err.localizedMessage ?: "ElevenLabs connection failed.")
                }
            )
        }
    }

    fun speak(
        rawText: String,
        settings: AppSettings,
        onError: ((String) -> Unit)? = null,
        onDone: () -> Unit = {}
    ) {
        val cleanText = stripMarkdownForSpeech(rawText)
        if (cleanText.isEmpty()) {
            mainHandler.post { onDone() }
            return
        }

        stopInternal()
        pendingOnDone = onDone

        val useElevenLabs = settings.elevenLabsEnabled &&
            settings.elevenLabsApiKey.isNotBlank() &&
            settings.elevenLabsVoiceId.isNotBlank()

        if (useElevenLabs) {
            activeSpeakJob = scope.launch {
                val res = elevenLabs.synthesizeToFile(
                    text = cleanText,
                    apiKey = settings.elevenLabsApiKey,
                    voiceId = settings.elevenLabsVoiceId,
                    modelId = settings.elevenLabsModelId
                )
                res.fold(
                    onSuccess = { audio ->
                        playMp3(
                            file = audio.file,
                            onPlayError = { err ->
                                onError?.invoke(err)
                                speakWithAndroidTts(cleanText, settings)
                            }
                        )
                    },
                    onFailure = { err ->
                        onError?.invoke(err.localizedMessage ?: "ElevenLabs error")
                        speakWithAndroidTts(cleanText, settings)
                    }
                )
            }
        } else {
            speakWithAndroidTts(cleanText, settings)
        }
    }

    private fun playMp3(
        file: File,
        onPlayStarted: (() -> Unit)? = null,
        onPlayError: ((String) -> Unit)? = null
    ) {
        runCatching {
            releasePlayer()
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    releasePlayer()
                    fireDoneOnMain()
                }
                setOnErrorListener { _, what, extra ->
                    releasePlayer()
                    onPlayError?.invoke("MediaPlayer error ($what/$extra)")
                    fireDoneOnMain()
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            onPlayStarted?.invoke()
        }.onFailure { err ->
            releasePlayer()
            onPlayError?.invoke(err.localizedMessage ?: "Playback failed")
            fireDoneOnMain()
        }
    }

    private fun speakWithAndroidTts(text: String, settings: AppSettings) {
        val tts = androidTts
        if (!ttsReady || tts == null) {
            fireDoneOnMain()
            return
        }
        runCatching {
            tts.language = Locale.forLanguageTag(settings.voiceLanguage.localeTag)
            tts.setSpeechRate(settings.ttsSpeechRate.coerceIn(0.6f, 2.0f))
            val id = "zenith_${UUID.randomUUID()}"
            val queued = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
            if (queued != TextToSpeech.SUCCESS) fireDoneOnMain()
        }.onFailure {
            fireDoneOnMain()
        }
    }

    private fun fireDoneOnMain() {
        mainHandler.post {
            val cb = pendingOnDone
            pendingOnDone = null
            cb?.invoke()
        }
    }

    private fun releasePlayer() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
    }

    private fun stopInternal() {
        activeSpeakJob?.cancel()
        activeSpeakJob = null
        pendingOnDone = null
        releasePlayer()
        runCatching { androidTts?.stop() }
    }

    fun stop() { stopInternal() }

    fun shutdown() {
        stopInternal()
        runCatching { androidTts?.shutdown() }
        androidTts = null
    }

    companion object {
        fun stripMarkdownForSpeech(raw: String): String {
            return raw
                .replace(Regex("```[\\s\\S]*?```"), " ")
                .replace(Regex("`([^`]*)`"), "$1")
                .replace(Regex("https?://\\S+"), "")
                .replace(Regex("[#*_~>|]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(750)
        }
    }
}
