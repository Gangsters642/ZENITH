package com.zenith.assistant.voice

object WakeWordMatcher {
    private val wakeTokens = listOf(
        "hey zenith",
        "ok zenith",
        "okay zenith",
        "zenith",
        "zineth",
        "zenit"
    )

    fun matches(transcript: String): Boolean {
        val cleaned = transcript.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (cleaned.isEmpty()) return false
        return wakeTokens.any { token -> cleaned == token || cleaned.contains(token) }
    }
}
