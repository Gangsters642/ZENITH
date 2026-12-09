package com.zenith.assistant.voice

object WakeWordMatcher {
    private val wakeTokens = listOf(
        "hey zenith",
        "hi zenith",
        "hai zenith",
        "ok zenith",
        "okay zenith",
        "hello zenith",
        "zenith",
        "zineth",
        "zenit",
        "zenet",
        "زینیت",
        "زینت",
        "ہائے زینیت",
        "ہائے زینت"
    )

    fun matches(transcript: String): Boolean {
        val raw = transcript.lowercase().trim()
        if (raw.isEmpty()) return false
        val asciiCleaned = raw.replace(Regex("[^a-z0-9\\u0600-\\u06FF ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return wakeTokens.any { token -> asciiCleaned == token || asciiCleaned.contains(token) }
    }
}
