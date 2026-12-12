package com.zenith.assistant.device

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import org.json.JSONObject

data class DeviceSettingsResult(
    val success: Boolean,
    val message: String,
    val data: JSONObject = JSONObject()
)

/**
 * Universal Mobile Settings & System Hardware Controller (`device_settings`).
 * Handles direct system controls (Brightness, Auto-Rotate, Screen Timeout, Volume per stream,
 * Ringer Mode, Do Not Disturb, Flashlight, Live Device Status) and opens exact Android Settings
 * or floating Quick Panels whenever OS permissions/manual toggles are required.
 */
class UniversalDeviceController(
    private val appContext: Context,
    private val deviceIntelligence: DeviceIntelligenceManager
) {

    fun execute(
        action: String,
        target: String = "",
        enabled: Boolean? = null,
        value: Int = -1,
        mode: String = ""
    ): DeviceSettingsResult {
        return when (action.trim().lowercase()) {
            "status" -> getFullDeviceStatus()
            "brightness" -> setBrightness(value, mode)
            "auto_rotate" -> setAutoRotate(enabled)
            "screen_timeout" -> setScreenTimeout(value)
            "volume" -> setVolumeControl(target, value, mode)
            "ringer_mode" -> setRingerMode(mode.ifBlank { target })
            "dnd" -> setDoNotDisturb(enabled)
            "flashlight" -> setFlashlight(enabled)
            "open_panel" -> openSettingsPanel(target.ifBlank { mode })
            else -> DeviceSettingsResult(
                false,
                "Unknown device_settings action '$action'. Use: status, brightness, auto_rotate, screen_timeout, volume, ringer_mode, dnd, flashlight, open_panel."
            )
        }
    }

    fun hasWriteSettingsPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Settings.System.canWrite(appContext) else true

    fun hasDndAccessPermission(): Boolean {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) nm.isNotificationPolicyAccessGranted else true
    }

    private fun requestWriteSettingsScreen(): DeviceSettingsResult {
        val opened = runCatching {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${appContext.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
        return DeviceSettingsResult(
            false,
            if (opened) "Sir ji, Modify System Settings permission allow kar dein (screen khol di hai), phir foran set kar doonga."
            else "Modify System Settings permission required. ZENITH Settings -> Automation se allow karein."
        )
    }

    private fun requestDndAccessScreen(): DeviceSettingsResult {
        val opened = runCatching {
            appContext.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        return DeviceSettingsResult(
            false,
            if (opened) "Sir ji, Do Not Disturb access allow kar dein (screen khol di hai), phir Silent/DND direct control hoga."
            else "Do Not Disturb access required. Settings se ZENITH ko allow karein."
        )
    }

    private fun setBrightness(percent: Int, mode: String): DeviceSettingsResult {
        if (!hasWriteSettingsPermission()) return requestWriteSettingsScreen()
        val m = mode.trim().lowercase()
        return runCatching {
            val cr = appContext.contentResolver
            if (m == "auto" || m == "adaptive") {
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
                return DeviceSettingsResult(true, "Auto brightness ON kar di sir.")
            }
            val pct = when {
                percent in 0..100 -> percent
                m == "max" || m == "full" -> 100
                m == "min" || m == "low" -> 10
                m == "medium" || m == "half" -> 50
                m == "up" -> (getCurrentBrightnessPercent() + 20).coerceAtMost(100)
                m == "down" -> (getCurrentBrightnessPercent() - 20).coerceAtLeast(5)
                else -> return DeviceSettingsResult(false, "Brightness level (0-100) ya auto/up/down batayein.")
            }
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            val raw = ((pct / 100.0) * 255.0).toInt().coerceIn(5, 255)
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, raw)
            DeviceSettingsResult(true, "Brightness $pct percent kar di sir.")
        }.getOrElse { DeviceSettingsResult(false, "Brightness set nahi ho saki: ${it.localizedMessage}") }
    }

    private fun getCurrentBrightnessPercent(): Int {
        return runCatching {
            val raw = Settings.System.getInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            ((raw * 100) / 255).coerceIn(0, 100)
        }.getOrDefault(50)
    }

    private fun setAutoRotate(enabled: Boolean?): DeviceSettingsResult {
        if (!hasWriteSettingsPermission()) return requestWriteSettingsScreen()
        if (enabled == null) return DeviceSettingsResult(false, "Auto-rotate ON ya OFF specify karein.")
        return runCatching {
            Settings.System.putInt(appContext.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0)
            DeviceSettingsResult(true, if (enabled) "Auto-rotate ON kar diya sir." else "Auto-rotate OFF kar diya sir.")
        }.getOrElse { DeviceSettingsResult(false, "Auto-rotate change nahi ho saka: ${it.localizedMessage}") }
    }

    private fun setScreenTimeout(seconds: Int): DeviceSettingsResult {
        if (!hasWriteSettingsPermission()) return requestWriteSettingsScreen()
        val sec = seconds.coerceIn(15, 1800)
        return runCatching {
            Settings.System.putInt(appContext.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, sec * 1000)
            val label = if (sec >= 60 && sec % 60 == 0) "${sec / 60} minute" else "$sec seconds"
            DeviceSettingsResult(true, "Screen timeout $label kar diya sir.")
        }.getOrElse { DeviceSettingsResult(false, "Screen timeout change nahi ho saka: ${it.localizedMessage}") }
    }

    private fun setVolumeControl(streamName: String, percent: Int, mode: String): DeviceSettingsResult {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = when (streamName.trim().lowercase()) {
            "ring", "ringer", "ringtone" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification", "notif" -> AudioManager.STREAM_NOTIFICATION
            "call", "voice" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        val maxVol = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val m = mode.trim().lowercase()

        return runCatching {
            when {
                percent in 0..100 -> {
                    val idx = ((percent / 100.0) * maxVol).toInt().coerceIn(0, maxVol)
                    am.setStreamVolume(stream, idx, AudioManager.FLAG_SHOW_UI)
                    DeviceSettingsResult(true, "Volume $percent percent kar diya sir.")
                }
                m == "mute" || m == "silent" -> {
                    am.setStreamVolume(stream, 0, AudioManager.FLAG_SHOW_UI)
                    DeviceSettingsResult(true, "Volume mute kar diya sir.")
                }
                m == "max" || m == "full" -> {
                    am.setStreamVolume(stream, maxVol, AudioManager.FLAG_SHOW_UI)
                    DeviceSettingsResult(true, "Volume full kar diya sir.")
                }
                m == "up" -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0)
                    DeviceSettingsResult(true, "Volume barha diya sir.")
                }
                m == "down" -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0)
                    DeviceSettingsResult(true, "Volume kam kar diya sir.")
                }
                else -> DeviceSettingsResult(false, "Volume value (0-100) ya up/down/mute/full batayein.")
            }
        }.getOrElse { DeviceSettingsResult(false, "Volume change nahi ho saka: ${it.localizedMessage}") }
    }

    private fun setRingerMode(rawMode: String): DeviceSettingsResult {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val m = rawMode.trim().lowercase()
        if ((m == "silent" || m == "mute") && !hasDndAccessPermission()) {
            return requestDndAccessScreen()
        }
        return runCatching {
            when (m) {
                "silent", "mute" -> {
                    am.ringerMode = AudioManager.RINGER_MODE_SILENT
                    DeviceSettingsResult(true, "Phone silent kar diya sir.")
                }
                "vibrate" -> {
                    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    DeviceSettingsResult(true, "Phone vibrate mode par laga diya sir.")
                }
                "normal", "ring", "sound" -> {
                    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    DeviceSettingsResult(true, "Phone normal sound mode par kar diya sir.")
                }
                else -> DeviceSettingsResult(false, "Ringer mode normal, vibrate, ya silent batayein.")
            }
        }.getOrElse { DeviceSettingsResult(false, "Ringer mode change nahi ho saka: ${it.localizedMessage}") }
    }

    private fun setDoNotDisturb(enabled: Boolean?): DeviceSettingsResult {
        if (!hasDndAccessPermission()) return requestDndAccessScreen()
        if (enabled == null) return DeviceSettingsResult(false, "DND ON ya OFF specify karein.")
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                nm.setInterruptionFilter(
                    if (enabled) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    else NotificationManager.INTERRUPTION_FILTER_ALL
                )
            }
            DeviceSettingsResult(true, if (enabled) "Do Not Disturb ON kar diya sir." else "Do Not Disturb OFF kar diya sir.")
        }.getOrElse { DeviceSettingsResult(false, "DND change nahi ho saka: ${it.localizedMessage}") }
    }

    private fun setFlashlight(enabled: Boolean?): DeviceSettingsResult {
        if (enabled == null) return DeviceSettingsResult(false, "Flashlight ON ya OFF specify karein.")
        return runCatching {
            val cm = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val backCam = cm.cameraIdList.firstOrNull { id ->
                val c = cm.getCameraCharacteristics(id)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: return DeviceSettingsResult(false, "Is phone mein rear flashlight nahi mili.")
            cm.setTorchMode(backCam, enabled)
            DeviceSettingsResult(true, if (enabled) "Flashlight ON kar di sir." else "Flashlight OFF kar di sir.")
        }.getOrElse { DeviceSettingsResult(false, "Flashlight error: ${it.localizedMessage}") }
    }

    private fun openSettingsPanel(panel: String): DeviceSettingsResult {
        val p = panel.trim().lowercase()
        val intentAction = when (p) {
            "internet", "mobile_data", "data" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_DATA_ROAMING_SETTINGS
            "wifi", "wi-fi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            "volume" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
            "nfc" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_NFC else Settings.ACTION_NFC_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display", "brightness", "dark_mode" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "audio" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "notifications" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "airplane", "flight" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "hotspot", "tethering", "wireless" -> Settings.ACTION_WIRELESS_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "privacy" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.ACTION_PRIVACY_SETTINGS else Settings.ACTION_SETTINGS
            "date", "time" -> Settings.ACTION_DATE_SETTINGS
            "developer" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return runCatching {
            appContext.startActivity(Intent(intentAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            DeviceSettingsResult(true, "${p.ifBlank { "Settings" }} panel khol diya sir.")
        }.getOrElse {
            runCatching {
                appContext.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                DeviceSettingsResult(true, "Settings khol di sir.")
            }.getOrElse { err ->
                DeviceSettingsResult(false, "Settings panel nahi khul saka: ${err.localizedMessage}")
            }
        }
    }

    private fun getFullDeviceStatus(): DeviceSettingsResult {
        val (storageMsg, storageJson) = deviceIntelligence.getStorageReport()
        val (netMsg, netJson) = deviceIntelligence.getNetworkStatus()
        val batIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val mediaVolPct = ((am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1))
        val ringer = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "Silent"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
            else -> "Normal"
        }
        val brightPct = getCurrentBrightnessPercent()
        val autoRotate = runCatching {
            Settings.System.getInt(appContext.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        }.getOrDefault(false)

        val json = JSONObject().apply {
            put("batteryPercent", batteryPct)
            put("charging", charging)
            put("storage", storageJson)
            put("network", netJson)
            put("mediaVolumePercent", mediaVolPct)
            put("ringerMode", ringer)
            put("brightnessPercent", brightPct)
            put("autoRotate", autoRotate)
            put("writeSettingsGranted", hasWriteSettingsPermission())
            put("dndAccessGranted", hasDndAccessPermission())
        }
        val msg = "Battery: $batteryPct%${if (charging) " (charging)" else ""} | $netMsg | $storageMsg | Brightness: $brightPct% | Volume: $mediaVolPct% | Ringer: $ringer | Auto-rotate: ${if (autoRotate) "ON" else "OFF"}."
        return DeviceSettingsResult(true, msg, json)
    }
}
