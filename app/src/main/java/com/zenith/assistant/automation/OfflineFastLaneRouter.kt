package com.zenith.assistant.automation

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager

data class FastLaneResult(
    val handled: Boolean,
    val reply: String = ""
)

/**
 * 0.2-second Fast-Lane ONLY for pure 1-step commands (zero 6-second LLM lag, zero unsolicited screen reading!).
 * Any multi-step, conversational, message, search, delete, or complex command passes straight to the AI Brain.
 */
object OfflineFastLaneRouter {

    private val multiStepSignals = listOf(
        " aur ", " and ", " phir ", " then ", " uske baad ", " और ", " اور ",
        "message", "msg", "type", "likh", "send", "bhej", "delete", "copy", "forward", "edit", "reply",
        "search", "dhoond", "find", "kya hai", "batao", "weather", "news", "block", "clear", "profile",
        "contact", "save", "3 dot", "3-dot", "three dot", "setting", "video", "har ", "second"
    )

    suspend fun tryHandle(context: Context, rawCommand: String): FastLaneResult {
        var text = rawCommand.lowercase().trim()
        // Strip leading wake-words so "Hey Pablo WhatsApp kholo" executes in 0.1s!
        text = text.replace(
            Regex("^(hey|hi|ok|okay|oye|yaar|bhai|boss|ہائے|ہیلو)?\\s*(pablo|bablo|bablu|zenith|jarvis|پابلو|بابلو|ببلو|جاروس|पाब्लो|बाब्लो|जेनिथ|जार्विस)?[, ]*"),
            ""
        ).trim()

        if (text.isEmpty() || text.length > 55) return FastLaneResult(false)

        val padded = " $text "
        if (multiStepSignals.any { padded.contains(it) }) return FastLaneResult(false)

        // 1. Flashlight ON / OFF
        if (text.contains("flash") || text.contains("torch") || text.contains("फ्लैश") || text.contains("ٹارچ")) {
            val turnOn = text.contains("on") || text.contains("jala") || text.contains("chala") || text.contains("ऑन")
            val turnOff = text.contains("off") || text.contains("band") || text.contains("bujha") || text.contains("बंद") || text.contains("ऑफ")
            if (turnOn xor turnOff) {
                if (setTorch(context, turnOn)) {
                    return FastLaneResult(true, if (turnOn) "Flashlight on sir." else "Flashlight off sir.")
                }
            }
        }

        // 2. Volume
        if (text.contains("volume") || text.contains("awaz") || text.contains("aawaz")) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            when {
                text.contains("mute") || text.contains("silent") -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                    return FastLaneResult(true, "Mute kar diya sir.")
                }
                text.contains("full") || text.contains("max") -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI)
                    return FastLaneResult(true, "Volume full sir.")
                }
                text.contains("up") || text.contains("tez") || text.contains("barha") -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                    return FastLaneResult(true, "Volume barha diya.")
                }
                text.contains("down") || text.contains("kam") -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                    return FastLaneResult(true, "Volume kam kar diya.")
                }
            }
        }

        // 3. Battery %
        if ((text.contains("battery") || text.contains("betry")) && !text.contains("saver")) {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) {
                return FastLaneResult(true, "Battery ${(level * 100) / scale} percent hai sir.")
            }
        }

        // 4. Instant Back / Home / Single Scroll
        if (text == "back" || text == "go back" || text == "wapis jao" || text == "peeche jao") {
            val svc = ZenithAccessibilityService.instance
                ?: return FastLaneResult(true, "Sir ji, Accessibility on kar dein.")
            if (svc.executeGlobalAction(GlobalActionType.BACK).success) return FastLaneResult(true, "Back sir.")
        }
        if (text == "home" || text == "go home" || text == "home screen") {
            val svc = ZenithAccessibilityService.instance
                ?: return FastLaneResult(true, "Sir ji, Accessibility on kar dein.")
            if (svc.executeGlobalAction(GlobalActionType.HOME).success) return FastLaneResult(true, "Home screen sir.")
        }
        if (text == "scroll down" || text == "neeche scroll karo" || text == "niche scroll karo" || text == "scroll karo") {
            val svc = ZenithAccessibilityService.instance
                ?: return FastLaneResult(true, "Sir ji, Accessibility on kar dein.")
            if (svc.performSwipe("DOWN").success) return FastLaneResult(true, "Scroll kar diya.")
        }
        if (text == "scroll up" || text == "upar scroll karo" || text == "uper scroll karo") {
            val svc = ZenithAccessibilityService.instance
                ?: return FastLaneResult(true, "Sir ji, Accessibility on kar dein.")
            if (svc.performSwipe("UP").success) return FastLaneResult(true, "Upar scroll kar diya.")
        }

        // 5. Instant 0.25s Single Visible Chat Open (e.g. "Meta AI ki chat kholo" / "Matter AI ki chat kholo")
        val hasChatWord = text.contains("chat") || text.contains("چैट") || text.contains("चैट") || text.contains("چیٹ")
        val hasOpenWord = text.contains("khol") || text.contains("open") || text.contains("खोल") || text.contains("کھول")
        if (hasChatWord && hasOpenWord) {
            val svc = ZenithAccessibilityService.instance
                ?: return FastLaneResult(true, "Sir ji, Accessibility on kar dein.")
            val target = text
                .replace(Regex("(ki|ka|ke|ko|chat|kholo|khol|do|karo|open|please|zara|bhai|boss|yaar|की|का|के|को|चैट|खोलो|खोल|करो|کی|کا|کے|کو|چیٹ|کھولو|کھول|کرو)"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (target.length in 2..36) {
                val res = svc.findAndTapSmart(target, preferProfile = false)
                if (res.success) {
                    val openedName = res.message.substringAfter("Opened \"", target).substringBefore("\"")
                    return FastLaneResult(true, "$openedName chat khul gayi sir.")
                }
                if (res.message.startsWith("CONFIRM_MATCH:")) {
                    return FastLaneResult(true, res.message.removePrefix("CONFIRM_MATCH:").trim())
                }
                if (res.message.startsWith("AMBIGUOUS:")) {
                    return FastLaneResult(true, res.message.removePrefix("AMBIGUOUS:").trim())
                }
            }
        }

        // 6. Instant 0.1s Single-App Launch (e.g. "WhatsApp kholo", "YouTube open karo")
        val appTriggers = listOf("open ", "kholo", "khol do", "khol de", "khol meri", "chala do", "launch ", "खोलो", "کھولو", "کھول")
        if (appTriggers.any { text.contains(it) }) {
            val targetApp = text
                .replace(Regex("\\b(open|launch|kholo|khol|do|de|meri|mera|chala|karo|please|zara|yaar|acha|खोलो|کھولو|کھول)\\b"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (targetApp.length in 2..22 && !targetApp.contains(" ")) {
                val launched = launchAppByLabel(context, targetApp)
                if (launched != null) {
                    return FastLaneResult(true, "$launched khul gaya sir.")
                }
            }
        }

        return FastLaneResult(false)
    }

    private fun setTorch(context: Context, on: Boolean): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val backCam = cm.cameraIdList.firstOrNull { id ->
                val c = cm.getCameraCharacteristics(id)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: return false
            cm.setTorchMode(backCam, on)
            true
        }.getOrDefault(false)
    }

    private fun launchAppByLabel(context: Context, query: String): String? {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull { ri ->
            val label = ri.loadLabel(pm)?.toString().orEmpty()
            label.equals(query, ignoreCase = true) || label.contains(query, ignoreCase = true)
        } ?: return null
        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launch)
            match.loadLabel(pm).toString()
        }.getOrNull()
    }
}
