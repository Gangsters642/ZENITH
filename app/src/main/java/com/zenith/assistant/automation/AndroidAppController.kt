package com.zenith.assistant.automation

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings

class AndroidAppController(private val appContext: Context) {

    @Suppress("DEPRECATION")
    fun listLaunchableApps(query: String = ""): List<InstalledAppInfo> {
        val pm = appContext.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            pm.queryIntentActivities(mainIntent, 0)
        }

        val cleaned = query.trim()
        return resolved
            .map { info ->
                InstalledAppInfo(
                    appName = info.loadLabel(pm)?.toString()?.trim().orEmpty(),
                    packageName = info.activityInfo.packageName
                )
            }
            .distinctBy { it.packageName }
            .filter { app ->
                cleaned.isEmpty() ||
                    app.appName.contains(cleaned, ignoreCase = true) ||
                    app.packageName.contains(cleaned, ignoreCase = true)
            }
            .sortedBy { it.appName.lowercase() }
    }

    fun launchApp(nameOrPackage: String): AutomationActionResult {
        val target = nameOrPackage.trim()
        if (target.isEmpty()) {
            return AutomationActionResult(false, message = "App name or package name cannot be empty.")
        }

        val pm = appContext.packageManager
        val directIntent = pm.getLaunchIntentForPackage(target)
        if (directIntent != null) {
            directIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                appContext.startActivity(directIntent)
                AutomationActionResult(true, message = "Opened app ($target).")
            }.getOrElse { err ->
                AutomationActionResult(false, message = "Failed to launch $target: ${err.localizedMessage}")
            }
        }

        val apps = listLaunchableApps(target)
        val match = apps.firstOrNull { it.appName.equals(target, ignoreCase = true) }
            ?: apps.firstOrNull()
            ?: return AutomationActionResult(false, message = "No installed launchable app matched \"$target\".")

        val launchIntent = pm.getLaunchIntentForPackage(match.packageName)
            ?: return AutomationActionResult(false, message = "App \"${match.appName}\" has no launchable activity.")

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            appContext.startActivity(launchIntent)
            AutomationActionResult(true, message = "Opened ${match.appName} (${match.packageName}).")
        }.getOrElse { err ->
            AutomationActionResult(false, message = "Failed to open ${match.appName}: ${err.localizedMessage}")
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String): AutomationActionResult {
        if (hour !in 0..23 || minute !in 0..59) {
            return AutomationActionResult(false, message = "Invalid alarm time: $hour:$minute (use 24h format 0-23, 0-59).")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentSafely(intent, "Opened Android Clock to set alarm for %02d:%02d.".format(hour, minute))
    }

    fun setTimer(seconds: Int, label: String): AutomationActionResult {
        if (seconds <= 0 || seconds > 86_400) {
            return AutomationActionResult(false, message = "Timer duration must be between 1 and 86400 seconds.")
        }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentSafely(intent, "Opened Android Clock to set a ${seconds}s timer.")
    }

    fun openDeviceSettings(section: String): AutomationActionResult {
        val action = when (section.trim().uppercase()) {
            "ACCESSIBILITY" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "NOTIFICATIONS", "NOTIFICATION_ACCESS" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            "WIFI" -> Settings.ACTION_WIFI_SETTINGS
            "BLUETOOTH" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "DISPLAY" -> Settings.ACTION_DISPLAY_SETTINGS
            "SOUND" -> Settings.ACTION_SOUND_SETTINGS
            "BATTERY" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return startIntentSafely(intent, "Opened Android ${section.ifBlank { "System" }} Settings.")
    }

    private fun startIntentSafely(intent: Intent, successMsg: String): AutomationActionResult {
        return runCatching {
            appContext.startActivity(intent)
            AutomationActionResult(true, message = successMsg)
        }.getOrElse { err ->
            AutomationActionResult(false, message = "No compatible Android app handled this request: ${err.localizedMessage}")
        }
    }
}
