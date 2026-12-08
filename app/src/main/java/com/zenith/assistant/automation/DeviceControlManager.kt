package com.zenith.assistant.automation

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class DevicePermissionsSnapshot(
    val hasAllFilesAccess: Boolean,
    val hasMediaAccess: Boolean,
    val hasContactsAccess: Boolean,
    val hasWriteSettings: Boolean,
    val hasDndAccess: Boolean
)

interface DeviceControlGateway {
    fun getDevicePermissions(): DevicePermissionsSnapshot
    fun getDeviceStatusJson(): JSONObject
    fun setVolume(stream: String, percent: Int): AutomationActionResult
    fun setFlashlight(enabled: Boolean): AutomationActionResult
    fun setBrightness(percent: Int): AutomationActionResult
    fun setDoNotDisturb(enabled: Boolean): AutomationActionResult
    fun setBatterySaverDirect(enabled: Boolean): AutomationActionResult
    fun getClipboardText(): AutomationActionResult
    fun setClipboardText(text: String): AutomationActionResult
    fun listFiles(relativePath: String, query: String): Pair<AutomationActionResult, JSONArray>
    fun readTextFile(relativePath: String): AutomationActionResult
    fun writeTextFile(relativePath: String, content: String): AutomationActionResult
    fun listGalleryMedia(type: String, limit: Int): Pair<AutomationActionResult, JSONArray>
    fun searchContacts(query: String): Pair<AutomationActionResult, JSONArray>
}

class DeviceControlManager(private val appContext: Context) : DeviceControlGateway {

    override fun getDevicePermissions(): DevicePermissionsSnapshot {
        val allFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

        val media = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

        val contacts = ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val writeSettings = Settings.System.canWrite(appContext)
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val dnd = nm?.isNotificationPolicyAccessGranted == true

        return DevicePermissionsSnapshot(
            hasAllFilesAccess = allFiles,
            hasMediaAccess = media,
            hasContactsAccess = contacts,
            hasWriteSettings = writeSettings,
            hasDndAccess = dnd
        )
    }

    override fun getDeviceStatusJson(): JSONObject {
        val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val actMgr = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

        val batteryPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val isCharging = bm?.isCharging == true
        val powerSave = pm?.isPowerSaveMode == true

        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = (stat.availableBytes / (1024.0 * 1024.0 * 1024.0))
        val totalGb = (stat.totalBytes / (1024.0 * 1024.0 * 1024.0))

        val memInfo = ActivityManager.MemoryInfo()
        actMgr?.getMemoryInfo(memInfo)
        val freeRamMb = memInfo.availMem / (1024 * 1024)
        val totalRamMb = memInfo.totalMem / (1024 * 1024)

        val mediaVol = am?.let {
            val max = it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            (it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / max
        } ?: -1

        return JSONObject().apply {
            put("batteryPercent", batteryPct)
            put("isCharging", isCharging)
            put("batterySaverOn", powerSave)
            put("mediaVolumePercent", mediaVol)
            put("storageFreeGb", String.format(java.util.Locale.US, "%.2f", freeGb))
            put("storageTotalGb", String.format(java.util.Locale.US, "%.2f", totalGb))
            put("ramFreeMb", freeRamMb)
            put("ramTotalMb", totalRamMb)
            put("androidVersion", Build.VERSION.RELEASE)
            put("deviceModel", "${Build.MANUFACTURER} ${Build.MODEL}")
        }
    }

    override fun setVolume(stream: String, percent: Int): AutomationActionResult {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return AutomationActionResult(false, message = "AudioManager unavailable.")
        val clamped = percent.coerceIn(0, 100)
        val streamType = when (stream.trim().uppercase()) {
            "RING", "RINGER" -> AudioManager.STREAM_RING
            "ALARM" -> AudioManager.STREAM_ALARM
            "NOTIFICATION", "NOTIFICATIONS" -> AudioManager.STREAM_NOTIFICATION
            "CALL", "VOICE" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        return runCatching {
            val max = am.getStreamMaxVolume(streamType)
            val target = (max * clamped) / 100
            am.setStreamVolume(streamType, target, 0)
            AutomationActionResult(true, message = "Set ${stream.ifBlank { "MEDIA" }} volume to $clamped% silently in background.")
        }.getOrElse { err ->
            AutomationActionResult(false, message = "Failed to change volume: ${err.localizedMessage}")
        }
    }

    override fun setFlashlight(enabled: Boolean): AutomationActionResult {
        val cm = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return AutomationActionResult(false, message = "CameraManager unavailable.")
        return runCatching {
            val backCameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return AutomationActionResult(false, message = "No camera flashlight found on this device.")

            cm.setTorchMode(backCameraId, enabled)
            AutomationActionResult(true, message = "Flashlight turned ${if (enabled) "ON" else "OFF"} silently in background.")
        }.getOrElse { err ->
            AutomationActionResult(false, message = "Flashlight error: ${err.localizedMessage}")
        }
    }

    override fun setBrightness(percent: Int): AutomationActionResult {
        if (!Settings.System.canWrite(appContext)) {
            return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "Modify System Settings permission is required to change brightness. Open Automation Hub → Modify System Settings to grant it."
            )
        }
        val clamped = percent.coerceIn(5, 100)
        val value = (clamped * 255) / 100
        return runCatching {
            Settings.System.putInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            AutomationActionResult(true, message = "Screen brightness set to $clamped% silently in background.")
        }.getOrElse { err ->
            AutomationActionResult(false, message = "Failed to set brightness: ${err.localizedMessage}")
        }
    }

    override fun setDoNotDisturb(enabled: Boolean): AutomationActionResult {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return AutomationActionResult(false, message = "NotificationManager unavailable.")
        if (!nm.isNotificationPolicyAccessGranted) {
            return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "Do Not Disturb access is not granted. Enable it in Automation Hub → Do Not Disturb Access."
            )
        }
        return runCatching {
            val filter = if (enabled) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL
            nm.setInterruptionFilter(filter)
            AutomationActionResult(true, message = "Do Not Disturb turned ${if (enabled) "ON" else "OFF"} silently in background.")
        }.getOrElse { err ->
            AutomationActionResult(false, message = "DND error: ${err.localizedMessage}")
        }
    }

    override fun setBatterySaverDirect(enabled: Boolean): AutomationActionResult {
        return runCatching {
            val ok = Settings.Global.putInt(appContext.contentResolver, "low_power", if (enabled) 1 else 0)
            if (ok) {
                AutomationActionResult(true, message = "Battery Saver turned ${if (enabled) "ON" else "OFF"} silently in background.")
            } else {
                AutomationActionResult(
                    success = false,
                    requiresPermission = true,
                    message = "Android blocked silent Battery Saver toggle (requires WRITE_SECURE_SETTINGS via ADB, or use run_background_ui_task with Accessibility)."
                )
            }
        }.getOrElse {
            AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "Android restricts silent Battery Saver changes without WRITE_SECURE_SETTINGS. You can use run_background_ui_task(target='BATTERY', clickText='Battery Saver', returnToZenith=true) if Accessibility is enabled."
            )
        }
    }

    override fun getClipboardText(): AutomationActionResult {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return AutomationActionResult(false, message = "Clipboard unavailable.")
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString().orEmpty()
        return AutomationActionResult(true, message = if (text.isEmpty()) "Clipboard is empty." else "Clipboard text retrieved.", details = text.take(1500))
    }

    override fun setClipboardText(text: String): AutomationActionResult {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return AutomationActionResult(false, message = "Clipboard unavailable.")
        cm.setPrimaryClip(ClipData.newPlainText("ZENITH", text))
        return AutomationActionResult(true, message = "Copied text to device clipboard.")
    }

    override fun listFiles(relativePath: String, query: String): Pair<AutomationActionResult, JSONArray> {
        if (!getDevicePermissions().hasAllFilesAccess) {
            return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "All Files Storage permission is not granted. Enable it in Automation Hub → All Files Storage."
            ) to JSONArray()
        }
        val root = Environment.getExternalStorageDirectory()
        val cleanRel = relativePath.trim().trimStart('/')
        val dir = if (cleanRel.isEmpty()) root else File(root, cleanRel)
        if (!dir.exists() || !dir.isDirectory) {
            return AutomationActionResult(false, message = "Folder not found: /storage/emulated/0/$cleanRel") to JSONArray()
        }
        val q = query.trim()
        val files = dir.listFiles()
            ?.filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) }
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            ?.take(40)
            .orEmpty()

        val arr = JSONArray().apply {
            files.forEach { f ->
                put(JSONObject().apply {
                    put("name", f.name)
                    put("isDir", f.isDirectory)
                    put("sizeBytes", if (f.isFile) f.length() else 0L)
                })
            }
        }
        return AutomationActionResult(true, message = "Listed ${files.size} item(s) in /$cleanRel.") to arr
    }

    override fun readTextFile(relativePath: String): AutomationActionResult {
        if (!getDevicePermissions().hasAllFilesAccess) {
            return AutomationActionResult(false, requiresPermission = true, message = "All Files Storage permission is required.")
        }
        val file = File(Environment.getExternalStorageDirectory(), relativePath.trim().trimStart('/'))
        if (!file.exists() || !file.isFile) {
            return AutomationActionResult(false, message = "File not found: $relativePath")
        }
        if (file.length() > 128 * 1024) {
            return AutomationActionResult(false, message = "File is too large (>128 KB) to read directly into chat.")
        }
        return runCatching {
            val content = file.readText(Charsets.UTF_8).take(4000)
            AutomationActionResult(true, message = "Read ${file.name}.", details = content)
        }.getOrElse { err ->
            AutomationActionResult(false, message = "Read error: ${err.localizedMessage}")
        }
    }

    override fun writeTextFile(relativePath: String, content: String): AutomationActionResult {
        if (!getDevicePermissions().hasAllFilesAccess) {
            return AutomationActionResult(false, requiresPermission = true, message = "All Files Storage permission is required.")
        }
        val file = File(Environment.getExternalStorageDirectory(), relativePath.trim().trimStart('/'))
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
            AutomationActionResult(true, message = "Saved file to /storage/emulated/0/${relativePath.trim().trimStart('/')}.")
        }.getOrElse { err ->
            AutomationActionResult(false, message = "Write error: ${err.localizedMessage}")
        }
    }

    override fun listGalleryMedia(type: String, limit: Int): Pair<AutomationActionResult, JSONArray> {
        if (!getDevicePermissions().hasMediaAccess) {
            return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "Gallery/Media permission is not granted. Enable it in Automation Hub → Gallery & Photos Access."
            ) to JSONArray()
        }
        val uri = when (type.trim().uppercase()) {
            "VIDEO", "VIDEOS" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED
        )
        val arr = JSONArray()
        val maxItems = limit.coerceIn(1, 30)
        runCatching {
            appContext.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                var count = 0
                while (cursor.moveToNext() && count < maxItems) {
                    arr.put(JSONObject().apply {
                        put("name", cursor.getString(nameCol) ?: "unknown")
                        put("sizeBytes", cursor.getLong(sizeCol))
                    })
                    count++
                }
            }
        }
        return AutomationActionResult(true, message = "Found ${arr.length()} recent ${type.ifBlank { "photo" }}(s) in Gallery.") to arr
    }

    override fun searchContacts(query: String): Pair<AutomationActionResult, JSONArray> {
        if (!getDevicePermissions().hasContactsAccess) {
            return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "Contacts permission is not granted. Enable it in Automation Hub → Contacts Access."
            ) to JSONArray()
        }
        val q = query.trim()
        val arr = JSONArray()
        runCatching {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val selection = if (q.isNotEmpty()) "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?" else null
            val selArgs = if (q.isNotEmpty()) arrayOf("%$q%") else null
            appContext.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                selection,
                selArgs,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numCol = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                var count = 0
                while (cursor.moveToNext() && count < 20) {
                    arr.put(JSONObject().apply {
                        put("name", cursor.getString(nameCol) ?: "")
                        put("number", cursor.getString(numCol) ?: "")
                    })
                    count++
                }
            }
        }
        return AutomationActionResult(true, message = "Found ${arr.length()} matching contact(s).") to arr
    }

    fun buildAllFilesPermissionIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${appContext.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${appContext.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildWriteSettingsPermissionIntent(): Intent {
        return Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${appContext.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildDndPermissionIntent(): Intent {
        return Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
