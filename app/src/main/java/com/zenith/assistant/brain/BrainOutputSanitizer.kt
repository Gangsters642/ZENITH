package com.zenith.assistant.brain

/**
 * Pure protocol-level output separator (ZERO hardcoded English phrase lists).
 * - Extracts ONLY the Master-facing channel inside <zenith_reply>...</zenith_reply> when present.
 * - Strips reasoning protocol tags (<think>, <reasoning>, <analysis>) and raw internal tool logs.
 * - Provides `hasProtocolReply()` so ChatRepository can detect un-enveloped internal thoughts
 *   after tool execution and self-heal without any brittle keyword blacklists.
 */
object BrainOutputSanitizer {

    private val REPLY_ENVELOPE = Regex("(?is)<zenith_reply>([\\s\\S]*?)</zenith_reply>")
    private val OPEN_REPLY_TAG = Regex("(?is)<zenith_reply>([\\s\\S]*)$")
    private val CLOSED_THINK_TAG = Regex("(?is)<(think|reasoning|analysis)>[\\s\\S]*?</\\1>")
    private val UNCLOSED_THINK_TAG = Regex("(?is)<(think|reasoning|analysis)>[\\s\\S]*$")
    private val RAW_TOOL_LOG_LINE = Regex("(?im)^\\s*(Executed tool\\(s\\):|Invoked ZENITH tools:|\\[TOOL_CALL_DISPATCHED:[^\\]]*\\]).*$")

    fun hasProtocolReply(raw: String): Boolean {
        val m = REPLY_ENVELOPE.find(raw)
        return m != null && m.groupValues[1].trim().isNotEmpty()
    }

    fun stripReasoningTags(raw: String): String {
        val enveloped = REPLY_ENVELOPE.find(raw)?.groupValues?.getOrNull(1)?.trim()
        if (!enveloped.isNullOrBlank()) {
            return enveloped
                .replace(CLOSED_THINK_TAG, "")
                .replace(RAW_TOOL_LOG_LINE, "")
                .trim()
        }
        val partialOpen = OPEN_REPLY_TAG.find(raw)?.groupValues?.getOrNull(1)?.trim()
        if (!partialOpen.isNullOrBlank()) {
            return partialOpen
                .replace(CLOSED_THINK_TAG, "")
                .replace(RAW_TOOL_LOG_LINE, "")
                .trim()
        }
        return raw
            .replace(CLOSED_THINK_TAG, "")
            .replace(UNCLOSED_THINK_TAG, "")
            .replace(RAW_TOOL_LOG_LINE, "")
            .trim()
    }

    fun isLeakedChainOfThought(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return true
        if (hasProtocolReply(trimmed)) return false
        return stripReasoningTags(trimmed).isBlank()
    }

    fun sanitizeFinalReply(
        raw: String,
        fallback: String = "Sir, kaam check kar liya — agar kuch aur karna ho to batayein."
    ): String {
        val cleaned = stripReasoningTags(raw)
        return if (cleaned.isBlank()) fallback else cleaned
    }
}
