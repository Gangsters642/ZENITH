package com.zenith.assistant.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.ArrayDeque

/**
 * Dual-Layer Full-Duplex Turn & Non-Destructive Task Queue Orchestrator.
 * Solves two real-world Call-Mode problems without a single hardcoded keyword:
 *
 * 1. SPEAKING + Master speaks (Barge-In):
 *    - TTS stops immediately, and Master's new utterance is passed to ZENITH Brain WITH the exact
 *      text ZENITH had spoken so far. Brain naturally decides whether to stay quiet, elaborate, or pivot.
 *
 * 2. EXECUTING_TASK + Master speaks a follow-up (Non-Destructive Queue):
 *    - Active task (e.g., reading YouTube title) is NEVER aborted or dropped!
 *    - Master's follow-up command (e.g., "now click 3-dot and read options") is cleanly queued in FIFO order
 *      and shown on the secondary live text layer (`Queued: ...`), then automatically executed the instant
 *      Task 1 finishes — preserving strict chronological order with zero jumbled replies.
 */
class VoiceTurnOrchestrator(
    private val scope: CoroutineScope
) {
    data class EnqueuedTurn(
        val userText: String,
        val interruptedContext: String? = null
    )

    private val lock = Any()
    private val queue = ArrayDeque<EnqueuedTurn>()

    @Volatile private var workerJob: Job? = null
    @Volatile private var isExecutingTask: Boolean = false
    @Volatile private var lastSpokenSoFar: String = ""
    @Volatile private var pendingInterruptContext: String? = null

    fun isBusy(): Boolean = isExecutingTask

    fun recordSpokenChunk(chunk: String) {
        synchronized(lock) {
            lastSpokenSoFar = if (lastSpokenSoFar.isBlank()) chunk
            else "$lastSpokenSoFar $chunk".takeLast(420)
        }
    }

    fun clearSpokenContext() {
        synchronized(lock) {
            lastSpokenSoFar = ""
        }
    }

    /**
     * Called when Hardware-DSP Barge-In interrupts active TTS playback.
     * Captures exact interrupted context so the next spoken utterance is Brain-aware.
     */
    fun markInterruptedDuringSpeech() {
        synchronized(lock) {
            if (lastSpokenSoFar.isNotBlank()) {
                pendingInterruptContext = lastSpokenSoFar
            }
        }
    }

    fun pendingCount(): Int = synchronized(lock) { queue.size }

    fun submitUtterance(
        utterance: String,
        onQueuedWhileBusy: (queuedText: String, queueSize: Int) -> Unit,
        executor: suspend (EnqueuedTurn) -> Unit
    ) {
        val clean = utterance.trim()
        if (clean.isEmpty()) return

        var wasBusy = false
        var currentSize = 0
        synchronized(lock) {
            val interruptCtx = pendingInterruptContext
            pendingInterruptContext = null
            queue.addLast(EnqueuedTurn(userText = clean, interruptedContext = interruptCtx))
            wasBusy = isExecutingTask
            currentSize = queue.size
            if (!isExecutingTask) {
                isExecutingTask = true
                startDrainLocked(executor)
            }
        }

        if (wasBusy) {
            onQueuedWhileBusy(clean, currentSize)
        }
    }

    private fun startDrainLocked(executor: suspend (EnqueuedTurn) -> Unit) {
        workerJob = scope.launch(Dispatchers.IO) {
            while (true) {
                val next = synchronized(lock) {
                    val item = queue.pollFirst()
                    if (item == null) {
                        isExecutingTask = false
                    }
                    item
                } ?: break

                try {
                    executor(next)
                } catch (_: Throwable) {
                    // Keep queue alive for subsequent turns even if one turn errors
                }
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            queue.clear()
            pendingInterruptContext = null
            lastSpokenSoFar = ""
            isExecutingTask = false
        }
        workerJob?.cancel()
        workerJob = null
    }
}
