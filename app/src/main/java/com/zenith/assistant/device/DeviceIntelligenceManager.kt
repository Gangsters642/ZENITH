package com.zenith.assistant.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale

class DeviceIntelligenceManager(private val appContext: Context) {

    fun getStorageReport(): Pair<String, JSONObject> {
        val stat = StatFs(Environment.getDataDirectory().path)
        val total = stat.totalBytes.coerceAtLeast(1L)
        val available = stat.availableBytes
        val used = (total - available).coerceAtLeast(0L)
        val gb = 1024.0 * 1024.0 * 1024.0

        val totalGb = String.format(Locale.US, "%.2f", total / gb)
        val freeGb = String.format(Locale.US, "%.2f", available / gb)
        val usedGb = String.format(Locale.US, "%.2f", used / gb)
        val usedPct = ((used * 100.0) / total).toInt()

        val json = JSONObject().apply {
            put("totalGb", totalGb)
            put("usedGb", usedGb)
            put("freeGb", freeGb)
            put("usedPercent", usedPct)
        }
        val msg = "Storage: $freeGb GB free out of $totalGb GB ($usedGb GB used, $usedPct%)."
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
            return "Media permission (Photos & Videos) is not granted. Allow it in App Info -> Permissions." to JSONObject().put("requiresPermission", true)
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
