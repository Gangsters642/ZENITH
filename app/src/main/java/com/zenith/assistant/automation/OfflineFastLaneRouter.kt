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

object OfflineFastLaneRouter {

    private val complexSignals = listOf(
        " aur ", " and ", " phir ", " then ", " uske baad ", " और ", " اور ",
        "message", "msg", "type", "likh", "send", "bhej", "delete", "copy", "forward", "edit", "reply",
        "search", "dhoond", "find", "kya hai", "batao", "weather", "news", "score", "rate",
        "unread", "notification", "profile", "share", "download", "contact", "save", "privacy", "setting"
    )

    suspend fun tryHandle(context: Context, rawCommand: String): FastLaneResult {
        val text = rawCommand.lowercase().trim()
        if (text.isEmpty() || text.length > 65) return FastLaneResult(false)

        val padded = " $text "
        if (complexSignals.any { padded.contains(it) }) return FastLaneResult(false)

        // 1. Flashlight ON / OFF
        if (text.contains("flash") || text.contains("torch") || text.contains("फ्लैश") || text.contains("ٹارچ")) {
            val turnOn = text.contains("on") || text.contains("jala") || text.contains("khol") || text.contains("chala") || text.contains("ऑन")
            val turnOff = text.contains("off") || text.contains("band") || text.contains("bujha") || text.contains("बंद") || text.contains("ऑफ")
            if (turnOn xor turnOff) {
                if (setTorch(context, turnOn)) {
                    return FastLaneResult(true, if (turnOn) "Flashlight on kar di hai boss!" else "Flashlight band kar di hai boss!")
                }
            }
        }

        // 2. Scroll / Swipe
        if (text == "scroll down" || text == "neeche scroll karo" || text == "niche scroll karo" || text == "scroll karo" || text == "neeche karo") {
            if (ZenithAccessibilityService.instance?.performSwipe("DOWN")?.success == true) {
                return FastLaneResult(true, "Neeche scroll kar diya boss.")
            }
        }
        if (text == "scroll up" || text == "upar scroll karo" || text == "uper scroll karo" || text == "upar karo") {
            if (ZenithAccessibilityService.instance?.performSwipe("UP")?.success == true) {
                return FastLaneResult(true, "Upar scroll kar diya boss.")
            }
        }

        // 3. Back / Home
        if (text == "back" || text == "go back" || text == "wapis jao" || text == "peeche jao" || text == "वापस जाओ") {
            if (ZenithAccessibilityService.instance?.executeGlobalAction(GlobalActionType.BACK)?.success == true) {
                return FastLaneResult(true, "Back aa gaya boss.")
            }
        }
        if (text == "home" || text == "go home" || text == "home screen") {
            if (ZenithAccessibilityService.instance?.executeGlobalAction(GlobalActionType.HOME)?.success == true) {
                return FastLaneResult(true, "Home screen par aa gaya boss.")
            }
        }

        // 4. Volume
        if (text.contains("volume") || text.contains("awaz") || text.contains("aawaz") || text.contains("वॉल्यूम")) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            when {
                text.contains("mute") || text.contains("silent") || text.contains("zero") -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                    return FastLaneResult(true, "Awaz mute kar di hai boss.")
                }
                text.contains("full") || text.contains("max") -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI)
                    return FastLaneResult(true, "Volume full kar diya hai boss!")
                }
                text.contains("up") || text.contains("tez") || text.contains("zyada") || text.contains("barha") -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                    return FastLaneResult(true, "Volume barha diya boss.")
                }
                text.contains("down") || text.contains("kam") || text.contains("halka") -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                    return FastLaneResult(true, "Volume kam kar diya boss.")
                }
            }
        }

        // 5. Battery Check
        if ((text.contains("battery") || text.contains("betry") || text.contains("बैटरी")) && !text.contains("saver")) {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) {
                return FastLaneResult(true, "Boss battery abhi ${(level * 100) / scale} percent hai.")
            }
        }

        // 6. Instant On-Screen Chat / Button Tap (EN / Roman Urdu / Urdu / Hindi)
        val hasChatWord = text.contains("chat") || text.contains("चैट") || text.contains("چیٹ")
        val hasOpenWord = text.contains("khol") || text.contains("open") || text.contains("खोल") || text.contains("کھول")
        val hasTapWord = text.contains("par click") || text.contains("pe click") || text.contains("par tap") || text.contains("pe tap") || text.contains("पर क्लिक") || text.contains("پہ کلک")
        if ((hasChatWord && hasOpenWord) || hasTapWord) {
            val target = text
                .replace(Regex("(ki|ka|ke|ko|par|pe|per|chat|kholo|khol|do|karo|open|click|tap|please|zara|bhai|boss|yaar|की|का|के|को|पर|चैट|खोलो|खोल|करो|क्लिक|کی|کا|کے|کو|پہ|چیٹ|کھولو|کھول|کرو|کلک)"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (target.length in 2..36) {
                val res = ZenithAccessibilityService.instance?.findAndTapSmart(target, preferProfile = false)
                if (res?.success == true) {
                    return FastLaneResult(true, "Khol diya boss!")
                }
            }
        }

        // 7. Instant Single-App Launch (e.g., "WhatsApp kholo", "YouTube खोलो")
        val appTriggers = listOf("open ", "kholo", "khol do", "chala do", "launch ", "खोलो", "کھولو")
        if (appTriggers.any { text.contains(it) }) {
            val targetApp = text
                .replace("open ", "")
                .replace("launch ", "")
                .replace("kholo", "")
                .replace("khol do", "")
                .replace("chala do", "")
                .replace("karo", "")
                .replace("खोलो", "")
                .replace("کھولو", "")
                .trim()
            if (targetApp.length in 2..22 && !targetApp.contains(" ")) {
                val launched = launchAppByLabel(context, targetApp)
                if (launched != null) {
                    return FastLaneResult(true, "$launched khul gaya hai boss, aage batayein!")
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
