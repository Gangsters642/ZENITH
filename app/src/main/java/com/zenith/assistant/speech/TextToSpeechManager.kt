package com.zenith.assistant.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

class TextToSpeechManager(appContext: Context) : TextToSpeech.OnInitListener {
    var elevenLabsSpeakDelegate: ((String) -> Boolean)? = null
    var elevenLabsStopDelegate: (() -> Unit)? = null


    private var tts: TextToSpeech? = TextToSpeech(appContext.applicationContext, this)
    private var isInitialized = false

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isInitialized = true
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _isSpeaking.value = true
                }

                override fun onDone(utteranceId: String?) {
                    _isSpeaking.value = false
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    _isSpeaking.value = false
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    _isSpeaking.value = false
                }
            })
        } else {
            isInitialized = false
            _statusMessage.value = "Text-to-Speech engine could not be initialized."
        }
    }

    fun speak(text: String, languageTag: String, speechRate: Float) {
        if (elevenLabsSpeakDelegate?.invoke(text) == true) return

        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        if (!isInitialized) {
            _statusMessage.value = "Text-to-Speech is still initializing or unavailable."
            return
        }

        val locale = Locale.forLanguageTag(languageTag)
        val langResult = tts?.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts?.setLanguage(Locale.US)
            _statusMessage.value = "Selected voice language unavailable; fell back to English (US)."
        } else {
            _statusMessage.value = null
        }

        tts?.setSpeechRate(speechRate.coerceIn(0.5f, 2.0f))
        tts?.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    fun stop() {
        elevenLabsStopDelegate?.invoke()

        tts?.stop()
        _isSpeaking.value = false
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        isInitialized = false
        _isSpeaking.value = false
    }
}
