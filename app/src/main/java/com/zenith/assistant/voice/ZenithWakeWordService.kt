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
import com.zenith.assistant.automation.OfflineFastLaneRouter
import android.provider.Settings
import com.zenith.assistant.overlay.ZenithFloatingBubbleService
import com.zenith.assistant.web.ZenithLiveAgentBus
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
    private var pendingSpeechBuffer = ""
    private var bufferHops = 0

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
                    _liveVisualState.value = "IDLE"
                    scheduleRestart(700L)
                }
                return START_STICKY
            }
            ACTION_INSTANT_LISTEN -> {
                if (_isRunning.value && !isStopping) {
                    isPausedForActiveMic = false
                    consecutiveCommandTimeouts = 0
                    mainHandler.removeCallbacks(restartRunnable)
                    releaseRecognizer()
                    state = AgentState.COMMAND_LISTEN
                    _liveVisualState.value = "LISTENING"
                    mainHandler.post { startListening(forCommand = true) }
                    return START_STICKY
                }
                // Service not yet running -> fall through to startForeground and listen immediately
            }
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _isRunning.value = false
        _liveVisualState.value = "IDLE"
            stopSelf()
            return START_NOT_STICKY
        }

        isStopping = false
        isPausedForActiveMic = false
        state = AgentState.WAKE_WORD
        consecutiveCommandTimeouts = 0
        activeInstance = this

        createChannel()
        val notification = buildNotification("Standby • Say \"Hey Pablo\" or \"Hey\"")

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            _isRunning.value = false
        _liveVisualState.value = "IDLE"
            stopSelf()
            return START_NOT_STICKY
        }

        _isRunning.value = true
        val instant = (intent?.action == ACTION_INSTANT_LISTEN)
        mainHandler.post { startListening(forCommand = instant) }
        return START_STICKY
    }

    private fun startListening(forCommand: Boolean) {
        if (isStopping || isPausedForActiveMic) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            stopSelf()
            return
        }

        state = if (forCommand) AgentState.COMMAND_LISTEN else AgentState.WAKE_WORD
        _liveVisualState.value = if (forCommand) "LISTENING" else "IDLE"
        updateNotification(
            if (forCommand) { ZenithLiveAgentBus.setHudText("Sun raha hoon..."); "Active • Listening for your command..." }
            else { ZenithLiveAgentBus.setHudText(""); "Standby • Say \"Hey Pablo\" or \"Hey\"" }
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
                        if (pendingSpeechBuffer.isNotBlank()) {
                            val flush = pendingSpeechBuffer.trim()
                            pendingSpeechBuffer = ""
                            bufferHops = 0
                            consecutiveCommandTimeouts = 0
                            handleSpokenCommand(flush)
                            return
                        }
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
                            if (pendingSpeechBuffer.isNotBlank()) {
                                val flush = pendingSpeechBuffer.trim()
                                pendingSpeechBuffer = ""
                                bufferHops = 0
                                handleSpokenCommand(flush)
                            } else {
                                scheduleRestart(450L)
                            }
                        } else {
                            consecutiveCommandTimeouts = 0
                            val combined = if (pendingSpeechBuffer.isBlank()) best else "$pendingSpeechBuffer $best".trim()
                            if (looksIncompleteUtterance(combined) && bufferHops < 2) {
                                pendingSpeechBuffer = combined
                                bufferHops++
                                ZenithLiveAgentBus.setHudStream("LISTENING (AAGE BOLEIN)", combined, isLiveStream = true)
                                scheduleRestart(160L)
                            } else {
                                pendingSpeechBuffer = ""
                                bufferHops = 0
                                handleSpokenCommand(combined)
                            }
                        }
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (isStopping || isPausedForActiveMic) return
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    if (forCommand) {
                        val liveText = matches.firstOrNull()?.trim().orEmpty()
                        if (liveText.isNotEmpty()) {
                            ZenithLiveAgentBus.setHudStream("LISTENING", liveText, isLiveStream = true)
                        }
                        return
                    }
                    if (matches.any { WakeWordMatcher.matches(it) }) {
                        handleWakeWordTriggered()
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                if (forCommand) {
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2400L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1900L)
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
        _liveVisualState.value = "SPEAKING"
        consecutiveCommandTimeouts = 0
        updateNotification("Activated • Ji sir, main haazir hoon!")

        val app = applicationContext as? ZenithApplication ?: return
        serviceScope.launch {
            val settings = app.container.settingsRepository.settingsFlow.first()
            if (settings.floatingBubbleEnabled && Settings.canDrawOverlays(this@ZenithWakeWordService)) {
                ZenithFloatingBubbleService.start(this@ZenithWakeWordService)
            }
            ZenithLiveAgentBus.setHudStream("ONLINE", "Ji sir, main haazir hoon!", isLiveStream = false)
            app.container.voiceOutputManager.speak(
                rawText = WAKE_GREETINGS.random(),
                settings = settings,
                onDone = {
                    if (!isStopping && !isPausedForActiveMic) {
                        state = AgentState.COMMAND_LISTEN
                        scheduleRestart(160L)
                    }
                }
            )
        }
    }

    private fun handleSpokenCommand(commandText: String) {
        releaseRecognizer()
        mainHandler.removeCallbacks(restartRunnable)

        val lower = commandText.lowercase()
        val sleepKeywords = listOf("stop listening", "bas karo", "go to sleep", "sleep mode", "shukriya zenith", "bye zenith", "offline ho jao", "abhi jao", "bubble hatao")
        if (sleepKeywords.any { lower.contains(it) }) {
            state = AgentState.SPEAKING
        _liveVisualState.value = "SPEAKING"
            val app = applicationContext as? ZenithApplication ?: return
            serviceScope.launch {
                val settings = app.container.settingsRepository.settingsFlow.first()
                ZenithFloatingBubbleService.stop(this@ZenithWakeWordService)
                ZenithLiveAgentBus.clearHud()
                app.container.voiceOutputManager.speak("Theek hai boss, offline ja raha hoon — jab zaroorat ho Hey Pablo bol dena!", settings) {
                    if (!isStopping && !isPausedForActiveMic) {
                        state = AgentState.WAKE_WORD
                        scheduleRestart(600L)
                    }
                }
            }
            return
        }

        ZenithLiveAgentBus.setHudStream("YOU SAID", commandText, isLiveStream = false)
        val fast = OfflineFastLaneRouter.tryHandle(this, commandText)
        if (fast.handled) {
            state = AgentState.SPEAKING
            _liveVisualState.value = "SPEAKING"
            ZenithLiveAgentBus.setHudText(fast.reply)
            updateNotification("Fast: ${fast.reply.take(45)}")
            val fastApp = applicationContext as? ZenithApplication ?: return
            serviceScope.launch {
                val cfg = fastApp.container.settingsRepository.settingsFlow.first()
                fastApp.container.voiceOutputManager.speak(
                    rawText = fast.reply,
                    settings = cfg,
                    onDone = {
                        if (!isStopping && !isPausedForActiveMic) {
                            state = if (cfg.continuousVoiceMode) AgentState.COMMAND_LISTEN else AgentState.WAKE_WORD
                            scheduleRestart(180L)
                        }
                    }
                )
            }
            return
        }

        state = AgentState.THINKING
        _liveVisualState.value = "THINKING"
        updateNotification("Heard: \"${commandText.take(45)}\"")

        val app = applicationContext as? ZenithApplication ?: return
        serviceScope.launch {
            val settings = app.container.settingsRepository.settingsFlow.first()
            val voicePrompt = "[ZENITH VIP AUTONOMOUS AGENT (PABLO): 1) NATURAL HUMAN REPLY ONLY: Talk like a smart, warm, witty VIP best friend (Roman Urdu/Urdu/English matching user). NEVER repeat raw tool outputs, element IDs, coordinates, or function names (NEVER say Tapped element [5] or Long-pressed element). Summarize naturally in your own words. 2) COMPLETE MULTI-STEP WORKFLOWS (DO NOT STOP HALFWAY): - DELETE MESSAGE: Call see_screen -> long_press_id(messageId) -> wait_seconds(0.5) -> see_screen -> tap the Delete/Trash icon in TOP BAR -> wait_seconds(0.4) -> see_screen -> read options (Delete for me / Delete for everyone / Cancel). If user did not specify which one, STOP and ask naturally: Sirf apni taraf se delete karoon ya sab ki taraf se (Delete for everyone)? Then tap their chosen option. - REACT / FORWARD / EDIT / REPLY: For Reply, use swipe_element(messageId, RIGHT) then type_into_focused_field. For React/Forward/Edit, long_press_id(messageId) -> wait_seconds(0.5) -> see_screen -> tap emoji reaction, Forward icon, or 3-dot -> Edit -> type_in_id -> Save. - DYNAMIC ADD CONTACT (WhatsApp OR Phone Contacts — ZERO HARDCODING): Open New Chat/Add Contact screen -> call see_screen to see ONLY the real visible fields (e.g. First name, Last name, Country code, Phone, Email if present) -> ask user step-by-step naturally -> fill each exact field using type_in_id(fieldId, value, submit=false). Know Pakistani phone numbers have 10 digits after +92 (e.g. 3001234567) or 11 digits starting with 03; if digits are incomplete, ask for the remaining digits. Always ask confirmation before tapping Save! - SETTINGS & PRIVACY (e.g. Profile Photo Privacy -> My contacts except / Only share with): Navigate via see_screen + find_and_tap (3-dot -> Settings -> Privacy -> Profile photo). When contact-selection screen opens, tell user you are there and ask which names to select, then search/tap each and save. 3) PHONETIC TOLERANCE & AVATAR RULE: Match STT phonetic typos (Matter AI = Meta AI). Use find_and_tap(target) for 1-step taps. NEVER tap <AVATAR/PROFILE-PIC | left> to open a chat. Obey negative constraints (send mat karna -> submit=false). Keep spoken replies crisp (1-2 natural sentences, no markdown).] $commandText"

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

            val replyText = sanitizeSpokenReply(outcome.fold(
                onSuccess = { it.aiMessage.content },
                onFailure = { "Sorry boss, connection issue aa gaya." }
            ))

            state = AgentState.SPEAKING
        _liveVisualState.value = "SPEAKING"
            ZenithLiveAgentBus.finishProgress()
            ZenithLiveAgentBus.setHudStream("PABLO", replyText, isLiveStream = false)
            updateNotification("Reply: ${replyText.take(48)}")

            app.container.voiceOutputManager.speak(
                rawText = replyText,
                settings = settings,
                onDone = {
                    val pending = pendingLifecycleAction
                    pendingLifecycleAction = null
                    when (pending) {
                        "FULL_SHUTDOWN" -> {
                            ZenithFloatingBubbleService.stop(this@ZenithWakeWordService)
                            ZenithLiveAgentBus.clearHud()
                            stopSelf()
                        }
                        "SLEEP_STANDBY" -> {
                            ZenithFloatingBubbleService.stop(this@ZenithWakeWordService)
                            ZenithLiveAgentBus.clearHud()
                            if (!isStopping && !isPausedForActiveMic) {
                                state = AgentState.WAKE_WORD
                                scheduleRestart(500L)
                            }
                        }
                        else -> {
                            if (!isStopping && !isPausedForActiveMic) {
                                state = if (settings.continuousVoiceMode) AgentState.COMMAND_LISTEN else AgentState.WAKE_WORD
                                scheduleRestart(180L)
                            }
                        }
                    }
                }
            )
        }
    }


    private fun looksIncompleteUtterance(text: String): Boolean {
        val t = text.lowercase().trim()
        val digits = t.filter { it.isDigit() }
        // User is dictating a phone number (3..9 digits so far, Pakistani numbers need 10-11 digits)
        if (digits.length in 3..9 && !t.contains("volume") && !t.contains("minute") && !t.contains("alarm") && !t.contains("timer") && !t.contains("baje")) {
            return true
        }
        val trailingConnectors = listOf(" aur", " phir", " usko", " uske", " matlab", " yani", " ke", " number hai", " naam hai")
        return trailingConnectors.any { t.endsWith(it) }
    }

    private fun sanitizeSpokenReply(raw: String): String {
        val cleaned = raw
            .replace(Regex("\\[[^\\]]{15,}\\]"), "")
            .replace(Regex("(?i)(tapped element \\[\\d+\\][^.!\\n]*[.!]?|long-pressed element \\[\\d+\\][^.!\\n]*[.!]?|tool_result[^\\n]*|executed global action[^.!\\n]*[.!]?)"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.isNotBlank()) cleaned else "Ho gaya boss, aage batayein!"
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
        _liveVisualState.value = "IDLE"
        super.onDestroy()
    }

    companion object {
        private val WAKE_GREETINGS = listOf(
            "Ji sir, main haazir hoon!",
            "Ji boss, hukum karein!",
            "Haazir hoon sir, kya scene hai?",
            "Bolen boss, full ready hoon!",
            "Ji sir, farmayein kya karna hai?"
        )

        private val HANDS_FREE_TOOL_ALLOWLIST = setOf(
            "find_and_tap",
            "see_screen",
            "tap_id",
            "long_press_id",
            "double_tap_id",
            "swipe_element",
            "drag_from_to",
            "clear_text_field",
            "swipe_screen",
            "type_in_id",
            "type_into_focused_field",
            "wait_seconds",
            "perform_global_action",
            "open_android_app",
            "list_active_notifications",
            "get_device_status",
            "set_volume",
            "set_flashlight",
            "set_brightness",
            "set_dnd_mode",
            "set_alarm",
            "set_timer",
            "search_contacts",
            "dial_phone_number",
            "draft_sms",
            "draft_whatsapp_message",
            "web_search",
            "read_webpage",
            "save_memory",
            "control_zenith_system",
            "create_routine",
            "delete_provider",
            "delete_routine",
            "get_app_settings",
            "get_automation_status",
            "list_providers",
            "list_routines",
            "open_device_settings",
            "run_routine_now",
            "set_continuous_voice_mode",
            "set_default_provider",
            "set_provider_enabled",
            "set_wake_word_service",
            "switch_active_provider",
            "test_provider_connection",
            "toggle_provider_fallback",
            "toggle_routine",
            "update_app_settings",
            "search_memory"
        )

        private const val CHANNEL_ID = "zenith_wake_word_channel"
        private const val NOTIFICATION_ID = 5001
        private const val ACTION_STOP = "com.zenith.assistant.STOP_WAKE_WORD"
        private const val ACTION_PAUSE_MIC = "com.zenith.assistant.PAUSE_WAKE_MIC"
        private const val ACTION_RESUME_MIC = "com.zenith.assistant.RESUME_WAKE_MIC"
        private const val ACTION_INSTANT_LISTEN = "com.zenith.assistant.INSTANT_LISTEN"

        private val _liveVisualState = MutableStateFlow("IDLE")
        val liveVisualState: StateFlow<String> = _liveVisualState.asStateFlow()

        @Volatile
        private var isPausedForActiveMic = false

        @Volatile
        private var activeInstance: ZenithWakeWordService? = null

        @Volatile
        private var pendingLifecycleAction: String? = null

        fun requestPendingAction(action: String) {
            pendingLifecycleAction = action
        }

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


        fun triggerInstantListen(context: Context): Boolean {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
            val intent = Intent(context, ZenithWakeWordService::class.java).apply {
                action = ACTION_INSTANT_LISTEN
            }
            if (_isRunning.value) {
                runCatching { context.startService(intent) }
            } else {
                ContextCompat.startForegroundService(context, intent)
            }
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
