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
 * Strictly limited to instant, stateless offline hardware switches (flashlight, volume, battery).
 * All apps, chats, navigation, and conversations go directly to the AI Brain so memory & context stay 100% intact.
 */
object OfflineFastLaneRouter {

    suspend fun tryHandle(context: Context, rawCommand: String): FastLaneResult {
        val text = rawCommand.lowercase().trim()
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (text.isEmpty() || words.size > 4) return FastLaneResult(false)

        // 1. Instant Flashlight ON / OFF
        if (text.contains("flash") || text.contains("torch") || text.contains("फ्लैश") || text.contains("ٹارچ")) {
            val turnOn = text.contains("on") || text.contains("jala") || text.contains("chala") || text.contains("ऑन")
            val turnOff = text.contains("off") || text.contains("band") || text.contains("bujha") || text.contains("बंद") || text.contains("ऑफ")
            if (turnOn xor turnOff) {
                if (setTorch(context, turnOn)) {
                    return FastLaneResult(true, if (turnOn) "Flashlight on kar di yaar." else "Flashlight band kar di.")
                }
            }
        }

        // 2. Instant Volume
        if (text.contains("volume") || text.contains("awaz") || text.contains("aawaz")) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            when {
                text.contains("mute") || text.contains("silent") -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                    return FastLaneResult(true, "Awaz mute kar di.")
                }
                text.contains("full") || text.contains("max") -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI)
                    return FastLaneResult(true, "Volume full kar diya.")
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

        // 3. Instant Battery %
        if ((text.contains("battery") || text.contains("betry")) && !text.contains("saver")) {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) {
                return FastLaneResult(true, "Battery abhi ${(level * 100) / scale} percent hai.")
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
}
