package com.zenith.assistant.brain.tools

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import kotlin.math.roundToInt

/**
 * Universal ground-truth hardware state reader.
 * Appended to device_settings responses so ZENITH Brain always verifies real device state
 * instead of guessing whether all requested profile attributes actually took effect.
 */
object DeviceHardwareSnapshot {

    fun captureCompact(context: Context): String = runCatching {
        val rawBri = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        }.getOrDefault(-1)

        val briStr = when {
            rawBri in 0..255 -> "${((rawBri / 255.0) * 100.0).roundToInt()}%"
            rawBri > 255 -> "$rawBri (raw)"
            else -> "unknown"
        }

        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxMedia = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curMedia = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxMedia)
        val volPct = ((curMedia.toDouble() / maxMedia.toDouble()) * 100.0).roundToInt()

        val ringerStr = when (am.ringerMode) {
            AudioManager.RINGER_MODE_VIBRATE -> "VIBRATE"
            AudioManager.RINGER_MODE_SILENT -> "SILENT"
            else -> "NORMAL"
        }

        "[Live Device State: Brightness=$briStr, MediaVol=${volPct}%, Ringer=$ringerStr]"
    }.getOrDefault("")
}
