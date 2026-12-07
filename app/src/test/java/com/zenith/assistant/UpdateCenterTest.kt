package com.zenith.assistant

import com.zenith.assistant.remote.RemoteConfigRepository
import com.zenith.assistant.update.ApkVerifier
import com.zenith.assistant.update.GitHubReleaseService
import com.zenith.assistant.update.VersionComparator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UpdateCenterTest {

    @Test
    fun versionComparatorEnforcesStrictUpgradeAndBlocksDowngrades() {
        assertTrue(VersionComparator.isNewerRelease(5, "1.4.0", 6, "1.5.0"))
        assertFalse(VersionComparator.isNewerRelease(5, "1.4.0", 5, "1.4.0"))
        assertFalse(VersionComparator.isNewerRelease(5, "1.4.0", 4, "1.3.0"))

        // Fallback to SemVer when release body omits versionCode
        assertTrue(VersionComparator.isNewerRelease(5, "1.4.0", null, "v1.4.1"))
        assertFalse(VersionComparator.isNewerRelease(5, "1.4.0", null, "v1.4.0"))
        assertFalse(VersionComparator.isNewerRelease(5, "1.4.0", null, "v1.3.9"))
    }

    @Test
    fun githubReleaseParserExtractsApkVersionCodeAndSha256AndBlocksUntrustedUrls() {
        val service = GitHubReleaseService()
        val fakeSha = "a".repeat(64)
        val json = """
            {
              "tag_name": "v1.5.0",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-07T12:00:00Z",
              "body": "versionCode: 6\nSHA-256: $fakeSha\nAdded Update Center.",
              "assets": [
                {
                  "name": "ZENITH-v1.5.0.apk",
                  "size": 12582912,
                  "browser_download_url": "https://github.com/Gangsters642/ZENITH/releases/download/v1.5.0/ZENITH-v1.5.0.apk"
                }
              ]
            }
        """.trimIndent()

        val release = service.parseReleaseJson(json).getOrThrow()
        assertEquals("1.5.0", release.versionName)
        assertEquals(6, release.versionCode)
        assertEquals(fakeSha, release.sha256Checksum)
        assertEquals("ZENITH-v1.5.0.apk", release.apkName)

        // Untrusted non-GitHub URL must be rejected
        assertFalse(GitHubReleaseService.isTrustedGitHubUrl("https://evil.example.com/app.apk"))
        assertFalse(GitHubReleaseService.isTrustedGitHubUrl("http://github.com/Gangsters642/ZENITH/app.apk"))
        assertTrue(GitHubReleaseService.isTrustedGitHubUrl("https://objects.githubusercontent.com/file.apk"))
    }

    @Test
    fun apkVerifierComputesAccurateSha256() {
        val temp = File.createTempFile("zenith_test_", ".apk")
        try {
            temp.writeText("zenith-apk-bytes")
            val sha = ApkVerifier.computeSha256(temp)
            assertEquals(64, sha.length)
            assertEquals(sha, ApkVerifier.computeSha256(temp))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun remoteConfigParsesDataOnlyJsonSafely() {
        val repo = RemoteConfigRepository()
        val raw = """
            {
              "configVersion": 2,
              "defaultSystemPrompt": "You are ZENITH.",
              "personalityTagline": "Think. Assist. Automate.",
              "featureFlags": { "voiceAutoSend": true },
              "recommendedModels": { "DEEPSEEK": "deepseek-chat" }
            }
        """.trimIndent()
        val parsed = repo.parseConfigJson(raw).getOrThrow()
        assertEquals(2, parsed.configVersion)
        assertEquals(true, parsed.featureFlags["voiceAutoSend"])
        assertEquals("deepseek-chat", parsed.recommendedModels["DEEPSEEK"])
    }
}
