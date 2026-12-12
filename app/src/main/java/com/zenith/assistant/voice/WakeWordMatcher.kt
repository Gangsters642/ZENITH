package com.zenith.assistant.voice

object WakeWordMatcher {
    private val phrasePatterns = listOf(
        "hey pablo",
        "hey bablo",
        "hey bablu",
        "ہے بابلو",
        "ہے پابلو",
        "हे पाब्लो",
        "हे बाब्लो",
        "हे जार्विस",
        "हे जेनिथ",
        "hey jarvis",
        "hi jarvis",
        "ok jarvis",
        "ہائے جاروس",
        "hay pablo",
        "hi pablo",
        "hai pablo",
        "ok pablo",
        "hello pablo",
        "hey pablu",
        "hey zenith",
        "hay zenith",
        "hi zenith",
        "hai zenith",
        "ok zenith",
        "okay zenith",
        "hello zenith",
        "hey buddy",
        "hay buddy",
        "hi buddy",
        "hey yaar",
        "hey yar",
        "hay yaar",
        "hay yar",
        "ہائے پبلو",
        "ہائے زینیت",
        "ہائے زینت",
        "ہائے بڈی"
    )

    private val singleWordTokens = setOf(
        "pablo", "bablo", "bablu", "بابلو", "ببلو", "پابلو", "पाब्लो", "बाब्लो", "जेनिथ", "जार्विस", "jarvis", "jarwis", "جاروس", "pablu", "pablow", "pabloo",
        "hey", "hay", "heyy", "haye", "hai",
        "buddy", "badi", "baddy", "body",
        "zenith", "zineth", "zenit", "zenet", "senit", "zenat",
        "پبلو", "زینیت", "زینت", "بڈی", "ہائے"
    )

    fun matches(transcript: String): Boolean {
        val cleaned = normalize(transcript)
        if (cleaned.isEmpty()) return false
        if (phrasePatterns.any { cleaned.contains(it) }) return true
        val words = cleaned.split(" ")
        return words.any { it in singleWordTokens }
    }

    fun extractTrailingCommand(transcript: String): String {
        var cleaned = normalize(transcript)
        for (phrase in phrasePatterns.sortedByDescending { it.length }) {
            if (cleaned.startsWith(phrase)) {
                cleaned = cleaned.removePrefix(phrase).trim()
                break
            }
        }
        val words = cleaned.split(" ").filter { it.isNotBlank() }.toMutableList()
        while (words.isNotEmpty() && words.first() in singleWordTokens) {
            words.removeAt(0)
        }
        val remaining = words.joinToString(" ").trim()
        return if (remaining.length >= 4) remaining else ""
    }

    private fun normalize(input: String): String {
        return input.lowercase()
            .replace(Regex("[^a-z0-9\\u0600-\\u06FF ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
