package com.zenith.assistant.voice

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.zenith.assistant.MainActivity
import com.zenith.assistant.ZenithApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

class ZenithWakeWordService : Service() {

    private enum class AgentState {
        WAKE_WORD,
        SPEAKING,
        COMMAND_LISTEN,
        THINKING
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var recognizer: SpeechRecognizer? = null
    private var isStopping = false
    private var state: AgentState = AgentState.WAKE_WORD
    private var consecutiveCommandTimeouts = 0

    private val restartRunnable = Runnable {
        if (!isStopping && !isPausedForActiveMic) {
            when (state) {
                AgentState.WAKE_WORD -> startListening(forCommand = false)
                AgentState.COMMAND_LISTEN -> startListening(forCommand = true)
                else -> {}
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_MIC -> {
                isPausedForActiveMic = true
                mainHandler.removeCallbacks(restartRunnable)
                releaseRecognizer()
                return START_STICKY
            }
            ACTION_RESUME_MIC -> {
                isPausedForActiveMic = false
                if (!isStopping && _isRunning.value) {
                    state = AgentState.WAKE_WORD
                    scheduleRestart(700L)
                }
                return START_STICKY
            }
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        isStopping = false
        isPausedForActiveMic = false
        state = AgentState.WAKE_WORD
        consecutiveCommandTimeouts = 0
        activeInstance = this

        createChannel()
        val notification = buildNotification("Standby • Say \"Hey\" or \"Buddy\"")

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        _isRunning.value = true
        mainHandler.post { startListening(forCommand = false) }
        return START_STICKY
    }

    private fun startListening(forCommand: Boolean) {
        if (isStopping || isPausedForActiveMic) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            stopSelf()
            return
        }

        state = if (forCommand) AgentState.COMMAND_LISTEN else AgentState.WAKE_WORD
        updateNotification(
            if (forCommand) "Active • Listening for your command..."
            else "Standby • Say \"Hey\" or \"Buddy\""
        )

        try {
            releaseRecognizer()
            val sr = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    if (isStopping || isPausedForActiveMic) return
                    if (forCommand) {
                        consecutiveCommandTimeouts++
                        if (consecutiveCommandTimeouts >= 3) {
                            // User is silent -> return quietly to standby wake-word mode
                            consecutiveCommandTimeouts = 0
                            state = AgentState.WAKE_WORD
                            scheduleRestart(600L)
                        } else {
                            scheduleRestart(450L)
                        }
                    } else {
                        scheduleRestart(800L)
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (isStopping || isPausedForActiveMic) return
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val best = matches.firstOrNull()?.trim().orEmpty()

                    if (!forCommand) {
                        val hit = matches.firstOrNull { WakeWordMatcher.matches(it) }
                        if (hit != null) {
                            val trailing = WakeWordMatcher.extractTrailingCommand(hit)
                            if (trailing.isNotEmpty()) {
                                handleSpokenCommand(trailing)
                            } else {
                                handleWakeWordTriggered()
                            }
                        } else {
                            scheduleRestart(400L)
                        }
                    } else {
                        if (best.isEmpty()) {
                            scheduleRestart(450L)
                        } else {
                            consecutiveCommandTimeouts = 0
                            handleSpokenCommand(best)
                        }
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (isStopping || isPausedForActiveMic || forCommand) return
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    if (matches.any { WakeWordMatcher.matches(it) }) {
                        handleWakeWordTriggered()
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, !forCommand)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                if (forCommand) {
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
                }
            }
            sr.startListening(intent)
        } catch (_: Exception) {
            scheduleRestart(1200L)
        }
    }

    private fun handleWakeWordTriggered() {
        releaseRecognizer()
        mainHandler.removeCallbacks(restartRunnable)
        state = AgentState.SPEAKING
        consecutiveCommandTimeouts = 0
        updateNotification("Activated • Yes sir, hukum karein...")

        val app = applicationContext as? ZenithApplication ?: return
        serviceScope.launch {
            val settings = app.container.settingsRepository.settingsFlow.first()
            app.container.voiceOutputManager.speak(
                rawText = "Yes sir.",
                settings = settings,
                onDone = {
                    if (!isStopping && !isPausedForActiveMic) {
                        state = AgentState.COMMAND_LISTEN
                        scheduleRestart(250L)
                    }
                }
            )
        }
    }

    private fun handleSpokenCommand(commandText: String) {
        releaseRecognizer()
        mainHandler.removeCallbacks(restartRunnable)

        val lower = commandText.lowercase()
        val sleepKeywords = listOf("stop listening", "bas karo", "band karo", "go to sleep", "sleep mode", "shukriya zenith", "bye zenith")
        if (sleepKeywords.any { lower.contains(it) }) {
            state = AgentState.SPEAKING
            val app = applicationContext as? ZenithApplication ?: return
            serviceScope.launch {
                val settings = app.container.settingsRepository.settingsFlow.first()
                app.container.voiceOutputManager.speak("Theek hai sir.", settings) {
                    if (!isStopping && !isPausedForActiveMic) {
                        state = AgentState.WAKE_WORD
                        scheduleRestart(600L)
                    }
                }
            }
            return
        }

        state = AgentState.THINKING
        updateNotification("Heard: \"${commandText.take(45)}\"")

        val app = applicationContext as? ZenithApplication ?: return
        serviceScope.launch {
            val settings = app.container.settingsRepository.settingsFlow.first()
            val voicePrompt = "[HANDS-FREE LIVE AGENT: User is currently controlling their phone by voice. ALWAYS call see_screen to read the full visible app (all WhatsApp chats, unread counts, YouTube videos, buttons) before answering or tapping. Use tap_id(id) to open any chat/video/button, type_into_focused_field(text, submit=true) to type/send, swipe_screen(DOWN/UP) to scroll, and list_active_notifications for unread alerts. Execute actions immediately without asking permission unless destructive. Reply in 1 short natural spoken sentence (max 15 words), no markdown.] $commandText"

            val prevFilter = app.container.toolRegistry.activeAllowedToolNames
            app.container.toolRegistry.activeAllowedToolNames = HANDS_FREE_TOOL_ALLOWLIST
            val outcome = try {
                app.container.chatRepository.sendMessage(
                    text = voicePrompt,
                    settings = settings
                )
            } finally {
                app.container.toolRegistry.activeAllowedToolNames = prevFilter
            }

            val replyText = outcome.fold(
                onSuccess = { it.aiMessage.content },
                onFailure = { "Sorry sir, connection issue aa gaya." }
            )

            state = AgentState.SPEAKING
            updateNotification("Reply: ${replyText.take(48)}")

            app.container.voiceOutputManager.speak(
                rawText = replyText,
                settings = settings,
                onDone = {
                    if (!isStopping && !isPausedForActiveMic) {
                        // Continuous automation: immediately listen for next command even inside YouTube/other apps!
                        state = if (settings.continuousVoiceMode) AgentState.COMMAND_LISTEN else AgentState.WAKE_WORD
                        scheduleRestart(300L)
                    }
                }
            )
        }
    }

    private fun releaseRecognizer() {
        runCatching {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    private fun scheduleRestart(delayMs: Long) {
        if (isStopping || isPausedForActiveMic) return
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "ZENITH Hands-Free Voice Agent",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps continuous background voice automation active."
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun updateNotification(text: String) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    private fun buildNotification(text: String) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
        .setContentTitle("ZENITH Voice Agent")
        .setContentText(text)
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .build()

    override fun onDestroy() {
        isStopping = true
        isPausedForActiveMic = false
        activeInstance = null
        mainHandler.removeCallbacks(restartRunnable)
        releaseRecognizer()
        serviceScope.cancel()
        _isRunning.value = false
        super.onDestroy()
    }

    companion object {
        private val HANDS_FREE_TOOL_ALLOWLIST = setOf(
            "see_screen",
            "tap_id",
            "click_screen_element",
            "tap_coordinates",
            "swipe_screen",
            "scroll_screen",
            "type_into_focused_field",
            "wait_seconds",
            "perform_global_action",
            "open_android_app",
            "list_installed_apps",
            "list_active_notifications",
            "dismiss_notification",
            "get_device_status",
            "set_volume",
            "set_flashlight",
            "set_brightness",
            "set_dnd_mode",
            "set_battery_saver",
            "set_alarm",
            "set_timer",
            "open_device_settings",
            "search_contacts",
            "dial_phone_number",
            "draft_sms",
            "draft_whatsapp_message",
            "save_memory",
            "search_memory"
        )

        private const val CHANNEL_ID = "zenith_wake_word_channel"
        private const val NOTIFICATION_ID = 5001
        private const val ACTION_STOP = "com.zenith.assistant.STOP_WAKE_WORD"
        private const val ACTION_PAUSE_MIC = "com.zenith.assistant.PAUSE_WAKE_MIC"
        private const val ACTION_RESUME_MIC = "com.zenith.assistant.RESUME_WAKE_MIC"

        @Volatile
        private var isPausedForActiveMic = false

        @Volatile
        private var activeInstance: ZenithWakeWordService? = null

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context): Boolean {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
            val intent = Intent(context, ZenithWakeWordService::class.java)
            ContextCompat.startForegroundService(context, intent)
            return true
        }

        fun stop(context: Context) {
            val intent = Intent(context, ZenithWakeWordService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }

        fun pauseForActiveMic(context: Context) {
            if (!_isRunning.value) return
            isPausedForActiveMic = true
            activeInstance?.let { svc ->
                svc.mainHandler.post {
                    svc.mainHandler.removeCallbacks(svc.restartRunnable)
                    svc.releaseRecognizer()
                }
                return
            }
            val intent = Intent(context, ZenithWakeWordService::class.java).apply { action = ACTION_PAUSE_MIC }
            runCatching { context.startService(intent) }
        }

        fun resumeAfterActiveMic(context: Context) {
            if (!_isRunning.value) return
            isPausedForActiveMic = false
            activeInstance?.let { svc ->
                svc.mainHandler.post {
                    svc.state = AgentState.WAKE_WORD
                    svc.scheduleRestart(700L)
                }
                return
            }
            val intent = Intent(context, ZenithWakeWordService::class.java).apply { action = ACTION_RESUME_MIC }
            runCatching { context.startService(intent) }
        }
    }
}
