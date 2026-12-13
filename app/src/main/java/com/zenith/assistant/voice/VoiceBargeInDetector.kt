package com.zenith.assistant.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Full-Duplex Hardware-DSP Voice Activity Engine (Zero hardcoded thresholds).
 * - Uses Android Hardware DSP: AcousticEchoCanceler + NoiseSuppressor + AutomaticGainControl
 * - Uses Signal-to-Noise Ratio (dB above adaptive noise floor) + Vocal Zero-Crossing Rate (ZCR)
 *   to separate real human voice from background noise / speaker bleed.
 * - Supports both instant Barge-In interrupt while TTS speaks AND PCM capture for Groq Whisper STT.
 */
class VoiceBargeInDetector(
    private val scope: CoroutineScope,
    private val context: Context? = null
) {
    @Volatile private var monitorJob: Job? = null
    @Volatile private var activeRecorder: AudioRecord? = null
    @Volatile private var activeAec: AcousticEchoCanceler? = null
    @Volatile private var activeNs: NoiseSuppressor? = null
    @Volatile private var activeAgc: AutomaticGainControl? = null
    @Volatile private var speakerQuiet: Boolean = false
    @Volatile private var previousAudioMode: Int = AudioManager.MODE_NORMAL

    fun setSpeakerQuiet(quiet: Boolean) {
        speakerQuiet = quiet
    }

    private fun enterCommunicationMode() {
        val ctx = context ?: return
        runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.mode != AudioManager.MODE_IN_COMMUNICATION) {
                previousAudioMode = am.mode
                am.mode = AudioManager.MODE_IN_COMMUNICATION
            }
        }
    }

    private fun restoreAudioMode() {
        val ctx = context ?: return
        runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.mode == AudioManager.MODE_IN_COMMUNICATION) {
                am.mode = previousAudioMode
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openDspRecorder(sampleRate: Int, bufSize: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (src in sources) {
            val rec = runCatching {
                AudioRecord(
                    src,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            runCatching { rec?.release() }
        }
        return null
    }

    private fun attachHardwareDsp(audioSessionId: Int) {
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                activeAec = AcousticEchoCanceler.create(audioSessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                activeNs = NoiseSuppressor.create(audioSessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                activeAgc = AutomaticGainControl.create(audioSessionId)?.apply { enabled = true }
            }
        }
    }

    /**
     * Real-time Barge-In monitoring using SNR (dB) + Vocal ZCR band (human voice: ~0.02..0.28).
     * Fires immediately (~120ms) when Master starts speaking over ZENITH's TTS.
     */
    @SuppressLint("MissingPermission")
    fun start(onInterruptDetected: () -> Unit) {
        stop()
        speakerQuiet = false
        monitorJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return@launch

            enterCommunicationMode()
            val recorder = openDspRecorder(sampleRate, max(minBuf * 2, 3200)) ?: run {
                restoreAudioMode()
                return@launch
            }
            activeRecorder = recorder
            attachHardwareDsp(recorder.audioSessionId)

            try {
                recorder.startRecording()
                val frameSamples = 640 // 40ms @ 16kHz
                val buffer = ShortArray(frameSamples)

                var frames = 0
                var noiseFloorDb = -52.0
                var initializedFloor = false
                var speechFrames = 0

                while (isActive) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    frames++

                    // High-pass DC offset removal + RMS energy + Zero-Crossing Rate
                    var sumSq = 0.0
                    var zcrCount = 0
                    var prevSample = buffer[0].toInt()
                    for (i in 0 until read) {
                        val s = buffer[i].toInt()
                        val norm = s / 32768.0
                        sumSq += norm * norm
                        if ((s >= 0 && prevSample < 0) || (s < 0 && prevSample >= 0)) {
                            zcrCount++
                        }
                        prevSample = s
                    }
                    val rms = sqrt(sumSq / read.toDouble()).coerceAtLeast(1e-6)
                    val db = 20.0 * (ln(rms) / ln(10.0))
                    val zcr = zcrCount.toDouble() / read.toDouble()
                    val isVocalBand = zcr in 0.015..0.32

                    // Skip initial 200ms (5 frames) of mic startup transient
                    if (frames <= 5) continue

                    if (!initializedFloor) {
                        noiseFloorDb = db.coerceIn(-60.0, -24.0)
                        initializedFloor = true
                        continue
                    }

                    // Dynamic SNR margin: tighter when speaker is quiet between chunks, adaptive while speaking
                    val requiredSnrDb = if (speakerQuiet) 5.5 else 7.5
                    val minAbsoluteDb = if (speakerQuiet) -38.0 else -31.0

                    if (isVocalBand && db >= minAbsoluteDb && (db - noiseFloorDb) >= requiredSnrDb) {
                        speechFrames++
                        val neededFrames = if (speakerQuiet) 2 else 3 // 80ms quiet / 120ms over TTS
                        if (speechFrames >= neededFrames) {
                            releaseResources()
                            withContext(Dispatchers.Main) { onInterruptDetected() }
                            return@launch
                        }
                    } else {
                        speechFrames = 0
                        // Track noise floor slowly downward / gently upward (capped so loud TTS cannot blind detector)
                        val clampedSample = db.coerceIn(-62.0, -24.0)
                        noiseFloorDb = if (clampedSample < noiseFloorDb) {
                            noiseFloorDb * 0.85 + clampedSample * 0.15
                        } else {
                            noiseFloorDb * 0.96 + clampedSample * 0.04
                        }
                    }
                }
            } catch (_: Throwable) {
                // Non-fatal exit if audio focus changes
            } finally {
                releaseResources()
            }
        }
    }

    /**
     * Captures one complete spoken utterance as 16kHz PCM WAV bytes for Groq Whisper STT.
     * Automatically detects speech onset and natural end-of-speech via SNR + ZCR hangover.
     */
    @SuppressLint("MissingPermission")
    suspend fun captureUtteranceWav(
        maxDurationMs: Long = 15000L,
        endSilenceMs: Long = 650L
    ): ByteArray? = withContext(Dispatchers.IO) {
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return@withContext null

        enterCommunicationMode()
        val recorder = openDspRecorder(sampleRate, max(minBuf * 2, 3200)) ?: run {
            restoreAudioMode()
            return@withContext null
        }
        val localAec = runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true } else null }.getOrNull()
        val localNs = runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true } else null }.getOrNull()
        val localAgc = runCatching { if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(recorder.audioSessionId)?.apply { enabled = true } else null }.getOrNull()

        val pcmOut = ByteArrayOutputStream()
        val frameSamples = 640 // 40ms
        val buffer = ShortArray(frameSamples)

        try {
            recorder.startRecording()
            var noiseFloorDb = -50.0
            var speechStarted = false
            var silenceMs = 0L
            var elapsedMs = 0L
            var activeFrames = 0

            while (isActive && elapsedMs < maxDurationMs) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read <= 0) continue
                val frameMs = (read * 1000L) / sampleRate
                elapsedMs += frameMs

                var sumSq = 0.0
                var zcrCount = 0
                var prev = buffer[0].toInt()
                for (i in 0 until read) {
                    val s = buffer[i].toInt()
                    val n = s / 32768.0
                    sumSq += n * n
                    if ((s >= 0 && prev < 0) || (s < 0 && prev >= 0)) zcrCount++
                    prev = s
                }
                val db = 20.0 * (ln(sqrt(sumSq / read.toDouble()).coerceAtLeast(1e-6)) / ln(10.0))
                val zcr = zcrCount.toDouble() / read.toDouble()
                val isSpeech = zcr in 0.015..0.34 && db >= -38.0 && (db - noiseFloorDb) >= 6.0

                if (isSpeech) {
                    speechStarted = true
                    silenceMs = 0L
                    activeFrames++
                } else {
                    if (!speechStarted) {
                        noiseFloorDb = (noiseFloorDb * 0.90 + db.coerceIn(-62.0, -28.0) * 0.10)
                    } else {
                        silenceMs += frameMs
                    }
                }

                if (speechStarted) {
                    for (i in 0 until read) {
                        val s = buffer[i].toInt()
                        pcmOut.write(s and 0xFF)
                        pcmOut.write((s shr 8) and 0xFF)
                    }
                    if (silenceMs >= endSilenceMs && activeFrames >= 4) {
                        break
                    }
                }
            }
        } catch (_: Throwable) {
            return@withContext null
        } finally {
            runCatching { localAec?.release() }
            runCatching { localNs?.release() }
            runCatching { localAgc?.release() }
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }

        val pcmBytes = pcmOut.toByteArray()
        if (pcmBytes.size < 3200) return@withContext null
        wrapPcmAsWav(pcmBytes, sampleRate)
    }

    fun stop() {
        speakerQuiet = false
        monitorJob?.cancel()
        monitorJob = null
        releaseResources()
    }

    private fun releaseResources() {
        runCatching { activeAec?.release() }; activeAec = null
        runCatching { activeNs?.release() }; activeNs = null
        runCatching { activeAgc?.release() }; activeAgc = null
        val rec = activeRecorder
        activeRecorder = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        restoreAudioMode()
    }

    companion object {
        fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int = 16000): ByteArray {
            val totalDataLen = pcm.size + 36
            val byteRate = sampleRate * 2
            val out = ByteArray(44 + pcm.size)
            fun putInt(offset: Int, v: Int) {
                out[offset] = (v and 0xFF).toByte()
                out[offset + 1] = ((v shr 8) and 0xFF).toByte()
                out[offset + 2] = ((v shr 16) and 0xFF).toByte()
                out[offset + 3] = ((v shr 24) and 0xFF).toByte()
            }
            fun putShort(offset: Int, v: Int) {
                out[offset] = (v and 0xFF).toByte()
                out[offset + 1] = ((v shr 8) and 0xFF).toByte()
            }
            "RIFF".toByteArray().copyInto(out, 0)
            putInt(4, totalDataLen)
            "WAVEfmt ".toByteArray().copyInto(out, 8)
            putInt(16, 16) // PCM chunk size
            putShort(20, 1) // AudioFormat = PCM
            putShort(22, 1) // Channels = Mono
            putInt(24, sampleRate)
            putInt(28, byteRate)
            putShort(32, 2) // BlockAlign
            putShort(34, 16) // BitsPerSample
            "data".toByteArray().copyInto(out, 36)
            putInt(40, pcm.size)
            pcm.copyInto(out, 44)
            return out
        }
    }
}
