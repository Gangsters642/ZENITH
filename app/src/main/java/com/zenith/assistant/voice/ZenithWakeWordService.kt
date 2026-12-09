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
import com.zenith.assistant.ui.navigation.ZenithNavigationBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class ZenithWakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var isStopping = false

    private val restartRunnable = Runnable {
        if (!isStopping && !isPausedForActiveMic) {
            startListeningCycle()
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
        activeInstance = this
        createChannel()
        val notification = buildNotification("Listening for \"Hey Zenith\"...")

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
        mainHandler.post { startListeningCycle() }
        return START_STICKY
    }

    private fun startListeningCycle() {
        if (isStopping || isPausedForActiveMic) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            stopSelf()
            return
        }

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
                    if (!isPausedForActiveMic) scheduleRestart(900L)
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    if (matches.any { WakeWordMatcher.matches(it) }) {
                        onWakeWordDetected()
                    } else if (!isPausedForActiveMic) {
                        scheduleRestart(500L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    if (matches.any { WakeWordMatcher.matches(it) }) {
                        onWakeWordDetected()
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            sr.startListening(intent)
        } catch (_: Exception) {
            if (!isPausedForActiveMic) scheduleRestart(1500L)
        }
    }

    private fun onWakeWordDetected() {
        // 1. Immediately pause and release the wake-word mic so VoiceScreen NEVER gets mic-busy error
        isPausedForActiveMic = true
        mainHandler.removeCallbacks(restartRunnable)
        releaseRecognizer()

        // 2. Speak "Yes sir" immediately
        val app = applicationContext as? ZenithApplication
        runCatching {
            app?.container?.textToSpeechManager?.speak("Yes sir", "en-US", 1.05f)
        }

        // 3. Signal VoiceScreen to auto-start listening and bring ZENITH to the foreground
        ZenithNavigationBus.triggerWakeWordSession()
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
            putExtra(EXTRA_WAKE_WORD_TRIGGERED, true)
        }
        runCatching { startActivity(launchIntent) }

        // 4. Post high-priority wake notification fallback (if Android blocks background launch without overlay permission)
        postWakeNotification(launchIntent)
    }

    private fun postWakeNotification(launchIntent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(WAKE_CHANNEL_ID, "ZENITH Wake Alerts", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val pi = PendingIntent.getActivity(
            this,
            5002,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val alert = NotificationCompat.Builder(this, WAKE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ZENITH Activated")
            .setContentText("Yes sir — listening for your command...")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(pi, true)
            .setAutoCancel(true)
            .setTimeoutAfter(4000L)
            .build()
        nm.notify(WAKE_ALERT_ID, alert)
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
                "ZENITH Wake-Word Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps hands-free Hey Zenith listening active."
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
        .setContentTitle("ZENITH Hands-Free Active")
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
        _isRunning.value = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "zenith_wake_word_channel"
        private const val WAKE_CHANNEL_ID = "zenith_wake_alert_channel"
        private const val NOTIFICATION_ID = 5001
        private const val WAKE_ALERT_ID = 5002
        private const val ACTION_STOP = "com.zenith.assistant.STOP_WAKE_WORD"
        private const val ACTION_PAUSE_MIC = "com.zenith.assistant.PAUSE_WAKE_MIC"
        private const val ACTION_RESUME_MIC = "com.zenith.assistant.RESUME_WAKE_MIC"
        const val EXTRA_WAKE_WORD_TRIGGERED = "zenith_wake_word_triggered"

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
                svc.mainHandler.post { svc.scheduleRestart(800L) }
                return
            }
            val intent = Intent(context, ZenithWakeWordService::class.java).apply { action = ACTION_RESUME_MIC }
            runCatching { context.startService(intent) }
        }
    }
}
