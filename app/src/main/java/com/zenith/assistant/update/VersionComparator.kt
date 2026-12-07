package com.zenith.assistant.update

object VersionComparator {

    private val versionCodeRegex = Regex(
        "(?:versionCode|version_code|build)\\s*[:=]\\s*(\\d+)",
        RegexOption.IGNORE_CASE
    )
    private val sha256Regex = Regex(
        "(?:sha-?256)\\s*[:=]\\s*([a-fA-F0-9]{64})",
        RegexOption.IGNORE_CASE
    )

    fun extractVersionCode(releaseBody: String): Int? =
        versionCodeRegex.find(releaseBody)?.groupValues?.getOrNull(1)?.toIntOrNull()

    fun extractSha256(text: String): String? {
        sha256Regex.find(text)?.groupValues?.getOrNull(1)?.let { return it.lowercase() }
        // Standard sha256sum file format: "<64-hex>  filename.apk"
        val plain = Regex("\\b([a-fA-F0-9]{64})\\b").find(text)?.groupValues?.getOrNull(1)
        return plain?.lowercase()
    }

    fun normalizeVersionName(tagOrVersion: String): String =
        tagOrVersion.trim().removePrefix("v").removePrefix("V")

    /**
     * Returns true ONLY if the remote release is strictly newer than the installed app.
     * Never allows downgrades or equal-version installs.
     */
    fun isNewerRelease(
        installedVersionCode: Int,
        installedVersionName: String,
        remoteVersionCode: Int?,
        remoteVersionName: String
    ): Boolean {
        if (remoteVersionCode != null) {
            return remoteVersionCode > installedVersionCode
        }
        return compareSemVer(remoteVersionName, installedVersionName) > 0
    }

    fun compareSemVer(a: String, b: String): Int {
        val partsA = parseCoreParts(a)
        val partsB = parseCoreParts(b)
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun parseCoreParts(version: String): List<Int> {
        val core = normalizeVersionName(version).substringBefore("-")
        return core.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    }
}
