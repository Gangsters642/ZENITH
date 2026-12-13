package com.zenith.assistant.voice

/**
 * Universal bilingual (Roman Urdu / Urdu / Hindi / English) STT & TTS intelligence layer.
 * Repairs common Android SpeechRecognizer phonetic mishearings without hardcoding app workflows.
 */
object ZenithVoiceNormalizer {

    private val ASSISTANT_MISHEARINGS = Regex(
        "^(ajay|ajey|dinesh|vineet|vinit|zenat|janet|zainab|bablo|bablu|pablo|zenith|jarvis)(\\s+(yaar|bhai|sir|bro))?\\b",
        RegexOption.IGNORE_CASE
    )

    private val TECH_REPAIRS: List<Pair<Regex, String>> = listOf(
        Regex("\\b(and\\s+tu\\s+and|and\\s+to\\s+end|and\\s+to\\s+and|end\\s+tu\\s+end|n\\s+to\\s+n)\\b", RegexOption.IGNORE_CASE) to "end-to-end",
        Regex("\\b(ine\\s+corruption|in\\s+corruption|incryption|in\\s+cryption|en\\s+cryption)\\b", RegexOption.IGNORE_CASE) to "encryption",
        Regex("\\b(matter\\s+ai|meta\\s+a\\s+i|mata\\s+ai)\\b", RegexOption.IGNORE_CASE) to "Meta AI",
        Regex("\\b(vibrate\\s+mod|vibration\\s+mod)\\b", RegexOption.IGNORE_CASE) to "vibrate mode",
        Regex("\\b(what's\\s+up|whats\\s+up|watsapp|whatsap)\\b(?=.*(khol|open|chat|message|msg|status|send|bhej))", RegexOption.IGNORE_CASE) to "WhatsApp",
        Regex("\\b(you\\s+tube|utube)\\b", RegexOption.IGNORE_CASE) to "YouTube",
        Regex("\\b(three\\s+dot|3\\s+dot|tree\\s+dot)\\b", RegexOption.IGNORE_CASE) to "3-dot",
        Regex("\\b(flash\\s+light)\\b", RegexOption.IGNORE_CASE) to "flashlight",
        Regex("\\b(quick\\s+setting)\\b", RegexOption.IGNORE_CASE) to "quick settings",
        Regex("\\b(seen\\s+hai|scene\\s+he)\\b", RegexOption.IGNORE_CASE) to "scene hai"
    )

    private val STOP_PHRASES = setOf(
        "stop", "bas", "bas karo", "ok bas", "ok ok bas", "ok ok bas stop karo",
        "bas stop", "bas stop karo", "ruko", "ruk jao", "chup", "chup karo",
        "cancel", "quiet", "shut up", "stop talking", "bolna band karo",
        "بس", "رکو", "بس کرو", "چپ"
    )

    private val TRAILING_CONNECTORS = listOf(
        " to", " toh", " aur", " phir", " fir", " lekin", " magar", " ke", " ki", " ka",
        " hai to", " and", " then", " but", " because", " kyunki", " agar",
        " تو", " اور", " پھر", " لیکن", " کہ", " तो", " और", " फिर"
    )

    /**
     * Picks the strongest transcript from Android SpeechRecognizer's N-best candidates
     * and applies universal phonetic tech-term cleanup.
     */
    fun pickAndNormalize(candidates: List<String>): String {
        val valid = candidates.map { it.trim() }.filter { it.isNotEmpty() }
        if (valid.isEmpty()) return ""

        // Prefer candidates containing clean tech keywords / clearer Latin-English words when scores tie
        val best = valid.maxByOrNull { scoreCandidate(it) } ?: valid.first()
        return normalizeTranscript(best)
    }

    private fun scoreCandidate(text: String): Int {
        val low = text.lowercase()
        var score = text.length.coerceAtMost(90)
        val bonusWords = listOf(
            "whatsapp", "youtube", "encryption", "end-to-end", "end to end",
            "zenith", "pablo", "jarvis", "brightness", "volume", "flashlight",
            "bluetooth", "wifi", "wi-fi", "settings", "notification", "status",
            "meta ai", "vibrate", "storage", "battery", "petrol", "dollar"
        )
        bonusWords.forEach { if (low.contains(it)) score += 35 }
        return score
    }

    fun normalizeTranscript(raw: String): String {
        var s = raw.trim().replace(Regex("\\s+"), " ")
        if (s.isEmpty()) return ""

        // Only rewrite leading misheard assistant names when followed by a real command/sentence
        if (s.split(" ").size >= 3) {
            s = ASSISTANT_MISHEARINGS.replace(s) { m ->
                val suffix = m.groupValues.getOrNull(2).orEmpty()
                if (suffix.isNotBlank()) "Zenith$suffix" else "Zenith"
            }
        }

        for ((pattern, replacement) in TECH_REPAIRS) {
            s = pattern.replace(s, replacement)
        }

        // Collapse accidental repeated stutters caused by bilingual STT (e.g. "end-to-end end-to-end")
        s = s.replace(Regex("\\b(end-to-end)(\\s+\\1)+\\b", RegexOption.IGNORE_CASE), "$1")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    fun isStopInterruptCommand(raw: String): Boolean {
        val low = raw.lowercase()
            .replace(Regex("[^a-z0-9\\u0600-\\u06FF\\u0900-\\u097F ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (low.isEmpty()) return false
        if (low in STOP_PHRASES) return true
        val words = low.split(" ")
        return words.size <= 6 && (
            (words.contains("bas") && (words.contains("stop") || words.contains("karo") || words.contains("ok"))) ||
            (words.contains("stop") && (words.contains("karo") || words.contains("talking") || words.contains("bolna"))) ||
            (words.contains("ruko") && words.size <= 3)
        )
    }

    /**
     * Detects when user paused briefly mid-sentence on a connector ("...hai to", "...aur", "...phir")
     * so Zenith keeps listening for 1 more segment instead of chopping off the command!
     */
    fun looksIncompleteTrailingClause(raw: String): Boolean {
        val trimmed = raw.trim().lowercase()
        if (trimmed.length < 12) return false
        return TRAILING_CONNECTORS.any { trimmed.endsWith(it) }
    }

    /**
     * Makes TTS speech sound smooth & natural (clean rupees, ranges, percentages, zero markdown/emojis).
     */
    fun cleanForNaturalTts(raw: String): String {
        return raw
            .replace(Regex("\\*+|`|#+|_"), "")
            .replace(Regex("\\bRs\\.?\\s*(\\d+)", RegexOption.IGNORE_CASE), "$1 rupees")
            .replace(Regex("(\\d+)\\s*/\\s*litre", RegexOption.IGNORE_CASE), "$1 per litre")
            .replace(Regex("(\\d+)\\s*-\\s*(\\d+)"), "$1 se $2")
            .replace("—", ", ")
            .replace("–", ", ")
            .replace("•", ", ")
            .replace(Regex("[✅👍🔥👀⚡✨🚀📱💬]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
