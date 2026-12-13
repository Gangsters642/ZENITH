package com.zenith.assistant.brain

/**
 * Universal output guard:
 * - Strips <think> / <reasoning> blocks (closed or truncated)
 * - Strips raw internal tool logs ("Executed tool(s): ...", "Invoked ZENITH tools: ...")
 * - Detects leaked internal English chain-of-thought so ChatRepository can trigger a clean final reply
 */
object BrainOutputSanitizer {

    private val COT_START_MARKERS = listOf(
        "let me analyze",
        "let me check",
        "let me think",
        "let me re-examine",
        "let me look",
        "let me plan",
        "let me reconsider",
        "the user asked:",
        "actually, let me",
        "actually the ",
        "wait —",
        "wait, the ",
        "hmm, it seems",
        "hmm, the ",
        "now i need to"
    )

    private val COT_BODY_SIGNALS = listOf(
        "the screen map shows",
        "let me analyze the current",
        "let me think about what's available",
        "let me plan:",
        "i should probably",
        "given the ambiguity",
        "let me reconsider",
        "android_agent(",
        "executed tool(s):"
    )

    fun stripReasoningTags(raw: String): String {
        var s = raw
            .replace(Regex("(?is)<think>[\\s\\S]*?</think>"), "")
            .replace(Regex("(?is)<reasoning>[\\s\\S]*?</reasoning>"), "")
            .replace(Regex("(?is)<think>[\\s\\S]*$"), "")
            .replace(Regex("(?im)^\\s*(Executed tool\\(s\\):|Invoked ZENITH tools:).*$"), "")
            .trim()
        return s
    }

    fun isLeakedChainOfThought(raw: String): Boolean {
        val cleaned = stripReasoningTags(raw)
        if (cleaned.isBlank()) return true
        val low = cleaned.lowercase()
        if (COT_START_MARKERS.any { low.startsWith(it) }) return true
        val hits = COT_BODY_SIGNALS.count { low.contains(it) }
        return hits >= 2
    }

    fun sanitizeFinalReply(raw: String, fallback: String = "Sir, kaam check kar liya — agar kuch reh gaya ho to batayein."): String {
        var s = stripReasoningTags(raw)
        if (s.isBlank()) return fallback

        // If reasoning text was prepended before a clean final paragraph, keep the clean tail
        if (isLeakedChainOfThought(s)) {
            val paragraphs = s.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotBlank() }
            val cleanTail = paragraphs.lastOrNull { p ->
                val pl = p.lowercase()
                !COT_START_MARKERS.any { pl.startsWith(it) } &&
                    COT_BODY_SIGNALS.none { pl.contains(it) } &&
                    p.length >= 6
            }
            if (!cleanTail.isNullOrBlank()) {
                s = cleanTail
            } else {
                return fallback
            }
        }
        return s.trim()
    }
}
