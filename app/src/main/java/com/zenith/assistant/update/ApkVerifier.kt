package com.zenith.assistant.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

class ApkVerifier(private val context: Context) {

    suspend fun verifyDownloadedApk(
        apkFile: File,
        expectedSha256: String?,
        installedVersionCode: Int
    ): VerificationResult = withContext(Dispatchers.IO) {
        if (!apkFile.exists() || apkFile.length() == 0L) {
            return@withContext VerificationResult(isValid = false, errorMessage = "Downloaded APK file is missing or empty.")
        }

        val actualSha = computeSha256(apkFile)
        val checksumVerified = if (!expectedSha256.isNullOrBlank()) {
            if (!actualSha.equals(expectedSha256.trim(), ignoreCase = true)) {
                return@withContext VerificationResult(
                    isValid = false,
                    sha256Hex = actualSha,
                    checksumVerified = false,
                    errorMessage = "SHA-256 checksum mismatch! File may be corrupted or tampered with."
                )
            }
            true
        } else {
            false
        }

        val pm = context.packageManager
        val archiveInfo = getArchivePackageInfo(pm, apkFile.absolutePath)
            ?: return@withContext VerificationResult(
                isValid = false,
                sha256Hex = actualSha,
                checksumVerified = checksumVerified,
                errorMessage = "Downloaded file is not a valid Android APK."
            )

        if (archiveInfo.packageName != context.packageName) {
            return@withContext VerificationResult(
                isValid = false,
                sha256Hex = actualSha,
                checksumVerified = checksumVerified,
                errorMessage = "Package ID mismatch (${archiveInfo.packageName} != ${context.packageName})."
            )
        }

        val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.versionCode.toLong()
        }

        if (archiveCode <= installedVersionCode.toLong()) {
            return@withContext VerificationResult(
                isValid = false,
                sha256Hex = actualSha,
                checksumVerified = checksumVerified,
                archiveVersionCode = archiveCode,
                errorMessage = "Refused downgrade/reinstall: APK versionCode ($archiveCode) is not newer than installed ($installedVersionCode)."
            )
        }

        // Verify signing identity compatibility when signatures are readable
        val installedSigs = getSigningCertDigests(getInstalledPackageInfo(pm, context.packageName))
        val archiveSigs = getSigningCertDigests(archiveInfo)
        if (installedSigs.isNotEmpty() && archiveSigs.isNotEmpty() && installedSigs != archiveSigs) {
            return@withContext VerificationResult(
                isValid = false,
                sha256Hex = actualSha,
                checksumVerified = checksumVerified,
                archiveVersionCode = archiveCode,
                errorMessage = "Signing certificate mismatch. This APK was signed with a different key than the installed ZENITH app."
            )
        }

        VerificationResult(
            isValid = true,
            sha256Hex = actualSha,
            checksumVerified = checksumVerified,
            archiveVersionCode = archiveCode
        )
    }

    @Suppress("DEPRECATION")
    private fun getArchivePackageInfo(pm: PackageManager, path: String): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            pm.getPackageArchiveInfo(path, flags)
        }
    }

    @Suppress("DEPRECATION")
    private fun getInstalledPackageInfo(pm: PackageManager, pkg: String): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(pkg, flags)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun getSigningCertDigests(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        } ?: return emptySet()

        return sigs.map { sig ->
            MessageDigest.getInstance("SHA-256")
                .digest(sig.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    companion object {
        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buffer = ByteArray(16 * 1024)
                var read = fis.read(buffer)
                while (read >= 0) {
                    digest.update(buffer, 0, read)
                    read = fis.read(buffer)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
