package com.zenith.assistant.update

enum class UpdateStatus(val label: String) {
    UP_TO_DATE("Up to Date"),
    UPDATE_AVAILABLE("Update Available"),
    CHECKING("Checking"),
    DOWNLOADING("Downloading"),
    DOWNLOAD_COMPLETE("Download Complete"),
    INSTALLING("Installing"),
    FAILED("Failed"),
    NO_INTERNET("No Internet")
}

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val versionCode: Int?,
    val releaseNotes: String,
    val publishedAt: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val sha256Checksum: String? = null,
    val sha256AssetUrl: String? = null
)

data class DownloadProgress(
    val bytesDownloaded: Long,
    val totalBytes: Long
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class VerificationResult(
    val isValid: Boolean,
    val sha256Hex: String = "",
    val checksumVerified: Boolean = false,
    val archiveVersionCode: Long? = null,
    val errorMessage: String? = null
)
