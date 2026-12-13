package com.zenith.assistant.voice

import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.UUID

/**
 * Universal Streaming TTS & Hands-Free Barge-In Controller.
 * Fixes 3 root issues simultaneously across ALL topics & apps:
 *  1. Long explanations NEVER cut off mid-way (chunks every reply cleanly into <=220-char sentences).
 *  2. Live bubble text stays 100% synchronized with the exact sentence currently being spoken.
 *  3. Dual-mode real-time barge-in (while speaking + 130ms zero-echo gap between sentences) lets
 *     Master interrupt anytime ("Ok ok bas karo" / speaking a new command) and jump straight to listening.
 */
class UniversalSpeechController(
    private val scope: CoroutineScope,
    private val bargeInDetector: VoiceBargeInDetector
) {
    private val queue = ArrayDeque<String>()

    @Volatile
    private var activeSessionId: String = ""

    @Volatile
    private var isSpeaking: Boolean = false

    @Volatile
    private var nextChunkJob: Job? = null

    private var ttsRef: TextToSpeech? = null
    private var onChunkStartCb: ((String) -> Unit)? = null
    private var onAllDoneCb: (() -> Unit)? = null
    private var onBargeInCb: (() -> Unit)? = null

    fun isCurrentlySpeaking(): Boolean = isSpeaking

    fun speak(
        tts: TextToSpeech?,
        rawText: String,
        enableBargeIn: Boolean,
        onChunkStart: (String) -> Unit,
        onAllDone: () -> Unit,
        onBargeIn: () -> Unit
    ) {
        stop(tts)
        val cleaned = ZenithVoiceNormalizer.cleanForNaturalTts(rawText)
        if (tts == null || cleaned.isBlank()) {
            onAllDone()
            return
        }

        val chunks = splitIntoSpeechChunks(cleaned, maxChunkChars = 220)
        if (chunks.isEmpty()) {
            onAllDone()
            return
        }

        ttsRef = tts
        onChunkStartCb = onChunkStart
        onAllDoneCb = onAllDone
        onBargeInCb = onBargeIn

        val sessionId = UUID.randomUUID().toString().take(8)
        activeSessionId = sessionId
        isSpeaking = true
        queue.clear()
        chunks.forEach { queue.addLast(it) }

        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (activeSessionId != sessionId) return
                bargeInDetector.setSpeakerQuiet(false)
            }

            override fun onDone(utteranceId: String?) {
                if (activeSessionId != sessionId) return
                handleChunkFinished(sessionId, enableBargeIn)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (activeSessionId != sessionId) return
                handleChunkFinished(sessionId, enableBargeIn)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (activeSessionId != sessionId) return
                handleChunkFinished(sessionId, enableBargeIn)
            }
        })

        // Start real-time barge-in monitor for medium/long explanations (> 85 chars or multi-chunk)
        if (enableBargeIn && (cleaned.length > 85 || chunks.size > 1)) {
            bargeInDetector.start {
                if (activeSessionId == sessionId && isSpeaking) {
                    stop(tts)
                    onBargeIn()
                }
            }
        }

        playNextChunk(sessionId)
    }

    private fun handleChunkFinished(sessionId: String, enableBargeIn: Boolean) {
        nextChunkJob?.cancel()
        nextChunkJob = scope.launch(Dispatchers.Main) {
            if (activeSessionId != sessionId) return@launch
            if (queue.isEmpty()) {
                isSpeaking = false
                bargeInDetector.stop()
                onAllDoneCb?.invoke()
                return@launch
            }
            // Brief 130ms zero-echo listening window between sentences so soft barge-in always catches!
            if (enableBargeIn) {
                bargeInDetector.setSpeakerQuiet(true)
                delay(130L)
            }
            if (activeSessionId != sessionId) return@launch
            bargeInDetector.setSpeakerQuiet(false)
            playNextChunk(sessionId)
        }
    }

    private fun playNextChunk(sessionId: String) {
        if (activeSessionId != sessionId) return
        val next = queue.pollFirst()
        if (next == null) {
            isSpeaking = false
            bargeInDetector.stop()
            onAllDoneCb?.invoke()
            return
        }
        onChunkStartCb?.invoke(next)
        val uttId = "z_${sessionId}_${queue.size}"
        runCatching {
            ttsRef?.speak(next, TextToSpeech.QUEUE_FLUSH, Bundle(), uttId)
        }.onFailure {
            handleChunkFinished(sessionId, enableBargeIn = false)
        }
    }

    fun stop(tts: TextToSpeech? = ttsRef) {
        activeSessionId = ""
        isSpeaking = false
        nextChunkJob?.cancel()
        nextChunkJob = null
        queue.clear()
        bargeInDetector.stop()
        runCatching { tts?.stop() }
    }

    companion object {
        fun splitIntoSpeechChunks(text: String, maxChunkChars: Int = 220): List<String> {
            val sentences = text
                .split(Regex("(?<=[.!?۔])\\s+"))
                .map { it.trim() }
                .filter { it.isNotBlank() }

            val out = mutableListOf<String>()
            val current = StringBuilder()

            fun flush() {
                if (current.isNotEmpty()) {
                    out.add(current.toString().trim())
                    current.clear()
                }
            }

            for (s in sentences) {
                if (s.length > maxChunkChars) {
                    flush()
                    // Split very long sentences cleanly on commas or word boundaries
                    var rem = s
                    while (rem.length > maxChunkChars) {
                        val cut = rem.take(maxChunkChars)
                        val splitAt = maxOf(cut.lastIndexOf(','), cut.lastIndexOf(' '))
                        val idx = if (splitAt > 40) splitAt else maxChunkChars
                        out.add(rem.substring(0, idx).trim())
                        rem = rem.substring(idx).trim().trimStart(',').trim()
                    }
                    if (rem.isNotBlank()) out.add(rem)
                } else if (current.length + s.length + 1 <= maxChunkChars) {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(s)
                } else {
                    flush()
                    current.append(s)
                }
            }
            flush()
            return out
        }
    }
}
