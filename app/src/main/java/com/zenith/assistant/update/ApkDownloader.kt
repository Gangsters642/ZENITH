package com.zenith.assistant.update

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class ApkDownloader(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    suspend fun downloadApk(
        release: ReleaseInfo,
        onProgress: (DownloadProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!GitHubReleaseService.isTrustedGitHubUrl(release.apkDownloadUrl)) {
            return@withContext Result.failure(IOException("Blocked untrusted download URL."))
        }

        val updatesDir = File(context.filesDir, "updates").apply { mkdirs() }
        // Clean up older downloaded APKs
        updatesDir.listFiles()?.forEach { it.delete() }

        val safeName = release.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val targetFile = File(updatesDir, safeName.ifBlank { "zenith-update.apk" })
        val tempFile = File(updatesDir, "${targetFile.name}.part")

        val request = Request.Builder()
            .url(release.apkDownloadUrl)
            .header("User-Agent", "ZENITH-Android-UpdateCenter")
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("APK download failed (HTTP ${response.code})."))
                }
                val body = response.body ?: return@withContext Result.failure(IOException("Empty APK response."))
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var read = input.read(buffer)
                        while (read >= 0) {
                            coroutineContext.ensureActive()
                            output.write(buffer, 0, read)
                            downloaded += read
                            onProgress(DownloadProgress(downloaded, totalBytes))
                            read = input.read(buffer)
                        }
                        output.flush()
                    }
                }
            }

            if (tempFile.length() == 0L) {
                tempFile.delete()
                return@withContext Result.failure(IOException("Downloaded APK file is empty."))
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            Result.success(targetFile)
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        }
    }
}
