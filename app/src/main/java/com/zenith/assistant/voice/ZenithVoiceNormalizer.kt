package com.zenith.assistant.voice

/**
 * Zero-hardcode speech formatter.
 * Contains NO hardcoded typo dictionaries, NO stop-word lists, and NO connector word lists.
 * Handles only N-best pass-through and Markdown/emoji stripping so TTS reads prose naturally.
 */
object ZenithVoiceNormalizer {

    fun pickAndNormalize(candidates: List<String>): String {
        return candidates.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    }

    fun normalizeTranscript(raw: String): String {
        return raw.trim().replace(Regex("\\s+"), " ")
    }

    fun isStopInterruptCommand(@Suppress("UNUSED_PARAMETER") raw: String): Boolean {
        // Barge-in is now 100% Audio-First + Brain-Driven (zero hardcoded stop words).
        return false
    }

    fun looksIncompleteTrailingClause(@Suppress("UNUSED_PARAMETER") raw: String): Boolean {
        // Turn-taking is now handled by Continuous VAD + Non-Destructive Queue (zero hardcoded connectors).
        return false
    }

    fun cleanForNaturalTts(raw: String): String {
        return raw
            .replace(Regex("\\*+|`|#+"), "")
            .replace(Regex("(?m)^\\s*[-•*]\\s+"), "")
            .replace("—", ", ")
            .replace("–", ", ")
            .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), "")
            .replace(Regex("[\\u2600-\\u27BF]+"), "")
            .replace(Regex("[\\t ]+"), " ")
            .replace(Regex("\\n{2,}"), ". ")
            .replace("\n", ". ")
            .replace(Regex("\\.{2,}"), ".")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
