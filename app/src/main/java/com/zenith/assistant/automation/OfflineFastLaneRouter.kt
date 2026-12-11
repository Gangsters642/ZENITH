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
 * 0.1s Instant Offline Fast-Lane Router.
 * Handles simple, unambiguous single-intent device/navigation commands locally with ZERO API latency.
 * Any multi-step or complex command (containing "aur", "and", "search", "message", "type", etc.)
 * is automatically passed straight to the full AI Brain.
 */
object OfflineFastLaneRouter {

    private val complexSignals = listOf(
        " aur ", " and ", " phir ", " then ", " uske baad ",
        "message", "msg", "type", "likh", "send", "bhej",
        "search", "dhoond", "find", "kya hai", "batao", "weather", "news", "score", "rate",
        "unread", "notification", "profile", "share", "download", "video"
    )

    fun tryHandle(context: Context, rawCommand: String): FastLaneResult {
        val text = rawCommand.lowercase().trim()
        if (text.isEmpty() || text.length > 55) return FastLaneResult(false)

        // Never intercept multi-step or conversational/web queries
        val padded = " $text "
        if (complexSignals.any { padded.contains(it) }) return FastLaneResult(false)

        // 1. Flashlight ON / OFF
        if (text.contains("flash") || text.contains("torch") || text.contains("light")) {
            val turnOn = text.contains("on") || text.contains("jala") || text.contains("khol") || text.contains("chala")
            val turnOff = text.contains("off") || text.contains("band") || text.contains("bujha")
            if (turnOn xor turnOff) {
                val ok = setTorch(context, turnOn)
                return if (ok) {
                    FastLaneResult(true, if (turnOn) "Flashlight on kar di hai boss!" else "Flashlight band kar di hai boss!")
                } else FastLaneResult(false)
            }
        }

        // 2. Instant Scroll / Swipe
        if (text == "scroll down" || text == "neeche scroll karo" || text == "niche scroll karo" || text == "scroll karo" || text == "neeche karo") {
            val res = ZenithAccessibilityService.instance?.performSwipe("DOWN")
            if (res?.success == true) return FastLaneResult(true, "Neeche scroll kar diya boss.")
        }
        if (text == "scroll up" || text == "upar scroll karo" || text == "uper scroll karo" || text == "upar karo") {
            val res = ZenithAccessibilityService.instance?.performSwipe("UP")
            if (res?.success == true) return FastLaneResult(true, "Upar scroll kar diya boss.")
        }

        // 3. Instant Back / Home / Recents
        if (text == "back" || text == "go back" || text == "wapis jao" || text == "peeche jao") {
            val res = ZenithAccessibilityService.instance?.executeGlobalAction(GlobalActionType.BACK)
            if (res?.success == true) return FastLaneResult(true, "Back aa gaya boss.")
        }
        if (text == "home" || text == "go home" || text == "home screen") {
            val res = ZenithAccessibilityService.instance?.executeGlobalAction(GlobalActionType.HOME)
            if (res?.success == true) return FastLaneResult(true, "Home screen par aa gaya boss.")
        }

        // 4. Instant Volume Up / Down / Mute
        if (text.contains("volume") || text.contains("awaz") || text.contains("aawaz")) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            when {
                text.contains("mute") || text.contains("silent") || text.contains("zero") -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                    return FastLaneResult(true, "Awaz mute kar di hai boss.")
                }
                text.contains("full") || text.contains("max") -> {
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI)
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

        // 5. Instant Battery Check (works completely offline)
        if ((text.contains("battery") || text.contains("betry")) && !text.contains("saver")) {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) {
                val pct = (level * 100) / scale
                return FastLaneResult(true, "Boss battery abhi $pct percent hai.")
            }
        }


        // 5b. Instant 0.15s On-Screen Chat / Item Tap (e.g. "Matter AI ki chat kholo", "Rizwan open karo", "Three dot par click karo")
        val isSingleChatOrTap = (text.contains("chat") && (text.contains("khol") || text.contains("open"))) ||
            text.contains("par click") || text.contains("pe click") || text.contains("par tap") || text.contains("pe tap")
        if (isSingleChatOrTap) {
            val target = text
                .replace(Regex("\\b(ki|ka|ke|ko|par|pe|per|chat|kholo|khol|do|karo|open|click|tap|please|zara|bhai|boss|yaar)\\b"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (target.length in 2..36) {
                val tapRes = ZenithAccessibilityService.instance?.findAndTapSmart(target, preferProfile = false)
                if (tapRes?.success == true) {
                    return FastLaneResult(true, "Khol diya boss!")
                }
            }
        }

        // 6. Instant Single-App Launch (e.g., "WhatsApp kholo", "open YouTube")
        val openTriggers = listOf("open ", "kholo", "khol do", "chala do", "launch ")
        if (openTriggers.any { text.contains(it) }) {
            val targetName = text
                .replace("open ", "")
                .replace("launch ", "")
                .replace("kholo", "")
                .replace("khol do", "")
                .replace("chala do", "")
                .replace("karo", "")
                .trim()
            if (targetName.length in 2..22 && !targetName.contains(" ")) {
                val launched = launchAppByLabel(context, targetName)
                if (launched != null) {
                    return FastLaneResult(true, "$launched khul gaya hai ji, aage batayein!")
                }
            }
        }

        return FastLaneResult(false)
    }

    private fun setTorch(context: Context, on: Boolean): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val backCam = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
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
