package com.zenith.assistant.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class UpdateServiceException(
    val status: UpdateStatus,
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

class GitHubReleaseService(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    suspend fun fetchLatestStableRelease(owner: String, repo: String): Result<ReleaseInfo> =
        withContext(Dispatchers.IO) {
            val cleanOwner = owner.trim()
            val cleanRepo = repo.trim()
            if (cleanOwner.isEmpty() || cleanRepo.isEmpty()) {
                return@withContext Result.failure(
                    UpdateServiceException(UpdateStatus.FAILED, "GitHub repository owner/name is not configured.")
                )
            }

            val url = "https://api.github.com/repos/$cleanOwner/$cleanRepo/releases/latest"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "ZENITH-Android-UpdateCenter")
                .get()
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    when (response.code) {
                        200 -> {
                            val parsed = parseReleaseJson(body).getOrElse { return@withContext Result.failure(it) }
                            val resolvedSha = parsed.sha256Checksum
                                ?: parsed.sha256AssetUrl?.let { fetchChecksumAsset(it) }
                            Result.success(parsed.copy(sha256Checksum = resolvedSha))
                        }
                        404 -> Result.failure(
                            UpdateServiceException(
                                UpdateStatus.FAILED,
                                "No published stable GitHub Release found yet for $cleanOwner/$cleanRepo."
                            )
                        )
                        403, 429 -> Result.failure(
                            UpdateServiceException(
                                UpdateStatus.FAILED,
                                "GitHub API rate limit reached (HTTP ${response.code}). Please try again later."
                            )
                        )
                        else -> Result.failure(
                            UpdateServiceException(
                                UpdateStatus.FAILED,
                                "GitHub Releases returned HTTP ${response.code}."
                            )
                        )
                    }
                }
            } catch (e: UnknownHostException) {
                Result.failure(UpdateServiceException(UpdateStatus.NO_INTERNET, "No internet connection.", e))
            } catch (e: SocketTimeoutException) {
                Result.failure(UpdateServiceException(UpdateStatus.FAILED, "Update check timed out.", e))
            } catch (e: IOException) {
                Result.failure(UpdateServiceException(UpdateStatus.FAILED, "Network error: ${e.localizedMessage}", e))
            }
        }

    internal fun parseReleaseJson(rawJson: String): Result<ReleaseInfo> {
        return try {
            val json = JSONObject(rawJson)
            if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
                return Result.failure(
                    UpdateServiceException(UpdateStatus.FAILED, "Latest release is a draft or prerelease.")
                )
            }

            val tagName = json.optString("tag_name").trim()
            if (tagName.isEmpty()) {
                return Result.failure(
                    UpdateServiceException(UpdateStatus.FAILED, "Release metadata is missing a version tag.")
                )
            }

            val body = json.optString("body").trim()
            val publishedAt = json.optString("published_at").take(10)
            val assets = json.optJSONArray("assets")
                ?: return Result.failure(UpdateServiceException(UpdateStatus.FAILED, "Release has no assets."))

            var apkName = ""
            var apkUrl = ""
            var apkSize = 0L
            var shaAssetUrl: String? = null

            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name").trim()
                val downloadUrl = asset.optString("browser_download_url").trim()
                if (name.endsWith(".apk", ignoreCase = true) && apkUrl.isEmpty()) {
                    apkName = name
                    apkUrl = downloadUrl
                    apkSize = asset.optLong("size", 0L)
                } else if (name.endsWith(".sha256", ignoreCase = true) && shaAssetUrl == null) {
                    shaAssetUrl = downloadUrl
                }
            }

            if (apkUrl.isEmpty()) {
                return Result.failure(
                    UpdateServiceException(UpdateStatus.FAILED, "Release $tagName does not contain an APK asset.")
                )
            }

            if (!isTrustedGitHubUrl(apkUrl)) {
                return Result.failure(
                    UpdateServiceException(UpdateStatus.FAILED, "Blocked untrusted APK download host.")
                )
            }

            val versionName = VersionComparator.normalizeVersionName(tagName)
            val versionCode = VersionComparator.extractVersionCode(body)
            val inlineSha = VersionComparator.extractSha256(body)

            Result.success(
                ReleaseInfo(
                    tagName = tagName,
                    versionName = versionName,
                    versionCode = versionCode,
                    releaseNotes = body.ifBlank { "No changelog provided." },
                    publishedAt = publishedAt,
                    apkName = apkName,
                    apkDownloadUrl = apkUrl,
                    apkSizeBytes = apkSize,
                    sha256Checksum = inlineSha,
                    sha256AssetUrl = shaAssetUrl?.takeIf { isTrustedGitHubUrl(it) }
                )
            )
        } catch (e: Exception) {
            Result.failure(UpdateServiceException(UpdateStatus.FAILED, "Invalid GitHub release JSON.", e))
        }
    }

    private fun fetchChecksumAsset(url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "ZENITH-Android-UpdateCenter")
                .get()
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                VersionComparator.extractSha256(res.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    companion object {
        private val TRUSTED_HOSTS = setOf(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        fun isTrustedGitHubUrl(url: String): Boolean {
            return runCatching {
                val uri = URI(url)
                uri.scheme.equals("https", ignoreCase = true) &&
                    TRUSTED_HOSTS.any { host ->
                        uri.host.equals(host, ignoreCase = true) ||
                            uri.host?.endsWith(".$host", ignoreCase = true) == true
                    }
            }.getOrDefault(false)
        }
    }
}
