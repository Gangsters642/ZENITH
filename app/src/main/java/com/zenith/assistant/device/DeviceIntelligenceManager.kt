package com.zenith.assistant.device

import android.Manifest
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale

class DeviceIntelligenceManager(private val appContext: Context) {

    /**
     * Matches Android / Samsung One UI Settings -> Storage using StorageStatsManager
     * with decimal GB (1,000,000,000 bytes = 1 GB), falling back to StatFs on older APIs.
     */
    fun getStorageReport(): Pair<String, JSONObject> {
        var totalBytes = 0L
        var freeBytes = 0L
        var source = "StatFs"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val ssm = appContext.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
                totalBytes = ssm.getTotalBytes(StorageManager.UUID_DEFAULT)
                freeBytes = ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
                source = "StorageStatsManager"
            }
        }

        if (totalBytes <= 0L) {
            val stat = StatFs(Environment.getDataDirectory().path)
            totalBytes = stat.totalBytes.coerceAtLeast(1L)
            freeBytes = stat.availableBytes
        }

        val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)
        val decimalGb = 1_000_000_000.0

        val totalGb = String.format(Locale.US, "%.1f", totalBytes / decimalGb)
        val freeGb = String.format(Locale.US, "%.1f", freeBytes / decimalGb)
        val usedGb = String.format(Locale.US, "%.1f", usedBytes / decimalGb)
        val usedPct = ((usedBytes * 100.0) / totalBytes.coerceAtLeast(1L)).toInt()

        val json = JSONObject().apply {
            put("totalGb", totalGb)
            put("usedGb", usedGb)
            put("freeGb", freeGb)
            put("usedPercent", usedPct)
            put("source", source)
        }
        val msg = "Phone storage: $usedGb GB used out of $totalGb GB ($freeGb GB free, $usedPct% full)."
        return msg to json
    }

    fun getNetworkStatus(): Pair<String, JSONObject> {
        return runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork
            val caps = if (network != null) cm.getNetworkCapabilities(network) else null
            val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val transport = when {
                caps == null -> "Offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Other"
            }
            val json = JSONObject().apply {
                put("connected", hasInternet)
                put("transport", transport)
            }
            val msg = if (hasInternet) "Connected via $transport." else "Device is currently offline."
            msg to json
        }.getOrElse {
            "Could not check network status: ${it.localizedMessage}" to JSONObject().put("connected", false)
        }
    }

    fun getMediaSummary(): Pair<String, JSONObject> {
        val hasImages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        val hasVideos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else hasImages

        if (!hasImages && !hasVideos) {
            return "Photos & Videos permission is not granted. Allow it in App Info -> Permissions." to JSONObject().put("requiresPermission", true)
        }

        val imgCount = if (hasImages) countUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI) else -1
        val vidCount = if (hasVideos) countUri(MediaStore.Video.Media.EXTERNAL_CONTENT_URI) else -1
        val json = JSONObject().put("images", imgCount).put("videos", vidCount)
        val msg = "Media on device: ${if (imgCount >= 0) "$imgCount images" else "images restricted"}, ${if (vidCount >= 0) "$vidCount videos" else "videos restricted"}."
        return msg to json
    }

    private fun countUri(uri: android.net.Uri): Int {
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count } ?: 0
        }.getOrDefault(0)
    }
}
