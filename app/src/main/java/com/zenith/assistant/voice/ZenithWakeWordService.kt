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
import com.zenith.assistant.agent.AgentPhase
import com.zenith.assistant.agent.AgentTaskStateTracker
import com.zenith.assistant.agent.withScopedTools
import kotlinx.coroutines.Job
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
    private var activeCommandJob: Job? = null
    private val bargeInDetector by lazy { VoiceBargeInDetector(serviceScope, applicationContext) }
    private val speechController by lazy { UniversalSpeechController(serviceScope, bargeInDetector) }
    private val turnOrchestrator by lazy { VoiceTurnOrchestrator(serviceScope) }
    @Volatile private var pendingClausePrefix: String = ""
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
        _liveAudioLevel.value = 0f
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
        _liveAudioLevel.value = 0f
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
        _liveAudioLevel.value = 0f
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
                override fun onRmsChanged(rmsdB: Float) {
                    if (forCommand && !isStopping && !isPausedForActiveMic) {
                        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        _liveAudioLevel.value = normalized
                    } else if (_liveAudioLevel.value != 0f) {
                        _liveAudioLevel.value = 0f
                    }
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { _liveAudioLevel.value = 0f }

                override fun onError(error: Int) {
                    if (isStopping || isPausedForActiveMic) return
                    _liveAudioLevel.value = 0f
                    val isHardError = error == SpeechRecognizer.ERROR_AUDIO ||
                        error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_SERVER ||
                        error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                    if (forCommand && isHardError) {
                        _liveVisualState.value = "ERROR"
                    }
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
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                if (forCommand) {
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 750L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 550L)
                }
            }
            sr.startListening(intent)
        } catch (_: Exception) {
            scheduleRestart(1200L)
        }
    }

    private fun handleWakeWordTriggered() {
        com.zenith.assistant.automation.ZenithAccessibilityService.instance?.stopAutoScrollFeed()
        activeCommandJob?.cancel()
        activeCommandJob = null
        AgentTaskStateTracker.setPhase(AgentPhase.LISTENING, "Listening...")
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
        val lower = commandText.lowercase().trim()
        val sleepKeywords = listOf(
            "stop listening", "bas karo", "go to sleep", "sleep mode",
            "shukriya zenith", "bye zenith", "offline ho jao", "abhi jao", "bubble hatao"
        )
        if (sleepKeywords.any { lower.contains(it) }) {
            com.zenith.assistant.automation.ZenithAccessibilityService.instance?.stopAutoScrollFeed()
        activeCommandJob?.cancel()
            val app = applicationContext as? ZenithApplication ?: return
            state = AgentState.SPEAKING
            _liveVisualState.value = "SPEAKING"
            ZenithFloatingBubbleService.stop(this)
            ZenithLiveAgentBus.clearHud()
            serviceScope.launch {
                val settings = app.container.settingsRepository.settingsFlow.first()
                app.container.voiceOutputManager.speak(
                    "Theek hai boss, offline ja raha hoon — jab zaroorat ho Hey Pablo bol dena!",
                    settings
                ) {
                    if (!isStopping && !isPausedForActiveMic) {
                        state = AgentState.WAKE_WORD
                        scheduleRestart(500L)
                    }
                }
            }
            return
        }

        activeCommandJob?.cancel()
        val app = applicationContext as? ZenithApplication ?: return

        activeCommandJob = serviceScope.launch {
            ZenithLiveAgentBus.setHudStream("YOU SAID", commandText, isLiveStream = false)

            // 1. 0.15s Instant Verified Fast-Lane (hardware, back/scroll, single app launch, single chat open)
            val fast = OfflineFastLaneRouter.tryHandle(this@ZenithWakeWordService, commandText)
            if (fast.handled) {
                state = AgentState.SPEAKING
                _liveVisualState.value = "SPEAKING"
                ZenithLiveAgentBus.setHudStream("PABLO", fast.reply, isLiveStream = false)
                updateNotification("Fast: ${fast.reply.take(45)}")
                val cfg = app.container.settingsRepository.settingsFlow.first()
                app.container.voiceOutputManager.speak(
                    rawText = fast.reply,
                    settings = cfg,
                    onDone = {
                        if (!isStopping && !isPausedForActiveMic) {
                            state = if (cfg.continuousVoiceMode) AgentState.COMMAND_LISTEN else AgentState.WAKE_WORD
                            scheduleRestart(40L)
                        }
                    }
                )
                return@launch
            }

            // 2. Full Autonomous AI Agent Execution
            state = AgentState.THINKING
            _liveVisualState.value = "THINKING"
            updateNotification("Heard: \"${commandText.take(45)}\"")

            val settings = app.container.settingsRepository.settingsFlow.first()
            // 1-Line Active App Context ONLY (NEVER dump chat messages or YouTube videos on Turn 1!)
            val liveScreenContext = runCatching {
                val pkg = com.zenith.assistant.automation.ZenithAccessibilityService.instance
                    ?.rootInActiveWindow?.packageName?.toString().orEmpty()
                if (pkg.isNotBlank() && pkg != applicationContext.packageName) {
                    "\nActive foreground app right now: $pkg (DO NOT read or summarize its content unless the user asks)."
                } else ""
            }.getOrDefault("")

            val voiceDirective = "VOICE_COMPANION_MODE\n" +
                "Use `android_agent` for ANY app/screen/top-bar automation and `device_settings` for instant mobile settings (brightness, volume, DND, ringer, auto-rotate, timeout, flashlight, status). Execute ONLY what Master asked — STOP immediately once done (zero extra unrequested actions!) (open_app -> tap/tap_text/long_press/type/scroll/find_scroll). " +
                "Complete ALL steps of the user's command in one turn without stopping halfway. " +
                "After any action, reply in 2-6 natural words ONLY (zero screen summaries, zero follow-up nagging)." +
                liveScreenContext

            val outcome = try {
                app.container.chatRepository.sendMessage(
                    text = commandText,
                    settings = settings,
                    systemDirectiveOverride = voiceDirective
                )
            } finally {
                app.container.toolRegistry.activeAllowedToolNames = null
            }

            val rawReply = outcome.fold(
                onSuccess = { it.aiMessage.content },
                onFailure = { err -> "Yaar abhi AI server se connect nahi ho saka (${err.localizedMessage?.take(55) ?: "network issue"}), zara API ya net check karna." }
            )
            val toolNotice = outcome.getOrNull()?.memoryNotice.orEmpty()
            val ranActionTool = toolNotice.contains("android_agent") || toolNotice.contains("device_settings")
            val cmdLow = commandText.lowercase()
            val asksExplanationOrInfo = cmdLow.contains("?") || listOf(
                "kya", "kiya", "hota", "hoti", "hote", "matlab", "meaning", "explain", "samjha",
                "batao", "bata ", "bataa", "btana", "define", "detail", "summary", "describe",
                "difference", "fark", "farq", "guide", "tutorial", "history", "story", "kahani",
                "news", "khabar", "weather", "mausam", "rate", "price", "wikipedia", "research",
                "what ", "why ", "how ", "who ", "when ", "where ", "tell me", "kaun", "kyun",
                "kaise", "kab", "kahan", "parho", "read", "joke", "haal", "advice", "mashwara"
            ).any { cmdLow.contains(it) }
            val replyText = sanitizeSpokenReply(rawReply, isActionCommand = (ranActionTool && !asksExplanationOrInfo))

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
                                scheduleRestart(40L)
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

    private fun sanitizeSpokenReply(raw: String, isActionCommand: Boolean = false): String {
        val preClean = ZenithVoiceNormalizer.cleanForNaturalTts(com.zenith.assistant.brain.BrainOutputSanitizer.sanitizeFinalReply(raw))
        var cleaned = preClean
            .replace(Regex("\\*+|`|#+"), "")
            .replace(Regex("\\[[^\\]]{12,}\\]"), "")
            .replace(Regex("(?i)(tapped element \\[\\d+\\][^.!\\n]*[.!]?|long-pressed element \\[\\d+\\][^.!\\n]*[.!]?|tool_result[^\\n]*|executed global action[^.!\\n]*[.!]?)"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return "Samajh nahi aaya sir, dobara bolein."

        if (cleaned.lowercase().contains("accessibility") && cleaned.length > 75 && isActionCommand) {
            return "Sir ji, Accessibility on kar dein."
        }

        if (isActionCommand) {
            val sentences = cleaned.split(Regex("(?<=[.!?۔])\\s+")).filter { it.isNotBlank() }.toMutableList()
            val naggingPatterns = listOf(
                "ab kya karna", "kya karna chahte", "kuch aur", "batayein batayein",
                "aage kya karoon", "would you like me to", "how can i help", "anything else",
                "let me know if you", "kya main koi", "aap bata dein"
            )
            while (sentences.size > 1 && naggingPatterns.any { sentences.last().lowercase().contains(it) }) {
                sentences.removeAt(sentences.lastIndex)
            }
            cleaned = sentences.take(1).joinToString(" ").trim()
            if (cleaned.length > 115) {
                cleaned = cleaned.take(112).substringBeforeLast(" ").ifBlank { cleaned.take(112) } + "."
            }
            return cleaned
        }

        // Explanations, Q&A, Research & Chat: NEVER cut off mid-explanation!
        // Only guard against Android TTS engine's hard 4000-char input buffer ceiling cleanly at a sentence boundary.
        if (cleaned.length > 3600) {
            val cut = cleaned.take(3600)
            val lastEnd = maxOf(cut.lastIndexOf('.'), cut.lastIndexOf('!'), cut.lastIndexOf('?'), cut.lastIndexOf('۔'))
            cleaned = if (lastEnd > 400) cut.substring(0, lastEnd + 1) else cut.substringBeforeLast(" ") + "."
        }
        return cleaned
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
        runCatching { speechController.stop() }
        runCatching { turnOrchestrator.clearAll() }
        runCatching { bargeInDetector.stop() }
        isStopping = true
        isPausedForActiveMic = false
        activeInstance = null
        mainHandler.removeCallbacks(restartRunnable)
        releaseRecognizer()
        serviceScope.cancel()
        _isRunning.value = false
        _liveVisualState.value = "IDLE"
        _liveAudioLevel.value = 0f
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
            "android_agent",
            "device_settings",
            "web_search",
            "fetch_latest_news",
            "search_wikipedia",
            "read_webpage",
            "get_storage_report",
            "save_memory",
            "search_memory",
            "delete_memory",
            "control_zenith_system"
        )

        private const val CHANNEL_ID = "zenith_wake_word_channel"
        private const val NOTIFICATION_ID = 5001
        private const val ACTION_STOP = "com.zenith.assistant.STOP_WAKE_WORD"
        private const val ACTION_PAUSE_MIC = "com.zenith.assistant.PAUSE_WAKE_MIC"
        private const val ACTION_RESUME_MIC = "com.zenith.assistant.RESUME_WAKE_MIC"
        private const val ACTION_INSTANT_LISTEN = "com.zenith.assistant.INSTANT_LISTEN"

        private val _liveVisualState = MutableStateFlow("IDLE")
        val liveVisualState: StateFlow<String> = _liveVisualState.asStateFlow()

        private val _liveAudioLevel = MutableStateFlow(0f)
        val liveAudioLevel: StateFlow<Float> = _liveAudioLevel.asStateFlow()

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
