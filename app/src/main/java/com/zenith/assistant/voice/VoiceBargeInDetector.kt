package com.zenith.assistant.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Lightweight Hardware-AEC Voice Activity Barge-In Monitor.
 * Active ONLY while ZENITH is speaking a long explanation (> 110 chars).
 * Lets Master interrupt naturally by speaking ("Ok ok bas stop karo" or starting a new command)
 * -> immediately stops TTS, releases mic cleanly, and switches straight to listening mode!
 */
class VoiceBargeInDetector(
    private val scope: CoroutineScope
) {
    @Volatile
    private var monitorJob: Job? = null

    @Volatile
    private var activeRecorder: AudioRecord? = null

    @Volatile
    private var activeAec: AcousticEchoCanceler? = null

    @SuppressLint("MissingPermission")
    fun start(onInterruptDetected: () -> Unit) {
        stop()
        monitorJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return@launch

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull() ?: return@launch

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder.release() }
                return@launch
            }

            activeRecorder = recorder
            runCatching {
                if (AcousticEchoCanceler.isAvailable()) {
                    val aec = AcousticEchoCanceler.create(recorder.audioSessionId)
                    aec?.enabled = true
                    activeAec = aec
                }
            }

            try {
                recorder.startRecording()
                val frameSamples = 960 // ~60ms at 16kHz
                val buffer = ShortArray(frameSamples)

                var frames = 0
                var baselineSum = 0.0
                var baselineCount = 0
                var consecutiveLoudFrames = 0

                while (isActive) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    frames++

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val v = buffer[i].toDouble()
                        sumSq += v * v
                    }
                    val rms = sqrt(sumSq / read.toDouble())

                    // Ignore first ~720ms (12 frames) of TTS startup transient
                    if (frames <= 12) continue

                    // Calibrate ambient + TTS speaker floor over ~360ms (frames 13..18)
                    if (frames <= 18) {
                        baselineSum += rms
                        baselineCount++
                        continue
                    }

                    val baseline = if (baselineCount > 0) baselineSum / baselineCount else 900.0
                    val threshold = maxOf(2350.0, baseline * 2.25)

                    if (rms >= threshold) {
                        consecutiveLoudFrames++
                        // ~240ms (4 consecutive frames) of clear human voice -> instant barge-in!
                        if (consecutiveLoudFrames >= 4) {
                            releaseResources()
                            withContext(Dispatchers.Main) {
                                onInterruptDetected()
                            }
                            return@launch
                        }
                    } else {
                        consecutiveLoudFrames = 0
                        // Slowly adapt floor downward/upward for varying TTS loudness
                        baselineSum = (baseline * 0.92 + rms * 0.08) * baselineCount
                    }
                }
            } catch (_: Throwable) {
                // Safe non-fatal exit if another audio source claims the mic
            } finally {
                releaseResources()
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
        releaseResources()
    }

    private fun releaseResources() {
        runCatching { activeAec?.release() }
        activeAec = null
        val rec = activeRecorder
        activeRecorder = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
    }
}
