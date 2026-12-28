package com.zenith.assistant.brain

/**
 * Enforces strict separation between internal developer/accessibility telemetry
 * and clean human-readable user responses.
 * - Extracts <zenith_reply>...</zenith_reply> when present.
 * - Strips reasoning tags, [Completed: ...] / [Failed: ...] raw tool summaries,
 *   and raw accessibility dumps (ACTIVE APP:, TOP:, MAIN:, BOT:, [RAW_UI_TREE], numbered UI nodes)
 *   unless the user explicitly requested a technical diagnostic dump.
 */
object BrainOutputSanitizer {

    private val REPLY_ENVELOPE = Regex("(?is)<zenith_reply>([\\s\\S]*?)</zenith_reply>")
    private val OPEN_REPLY_TAG = Regex("(?is)<zenith_reply>([\\s\\S]*)$")
    private val CLOSED_THINK_TAG = Regex("(?is)<(think|reasoning|analysis)>[\\s\\S]*?</\\1>")
    private val UNCLOSED_THINK_TAG = Regex("(?is)<(think|reasoning|analysis)>[\\s\\S]*$")
    private val RAW_UI_TREE_BLOCK = Regex("(?is)\\[RAW_UI_TREE\\][\\s\\S]*$")
    private val RAW_TOOL_LOG_LINE = Regex(
        "(?im)^\\s*(Executed tool\\(s\\):|Invoked ZENITH tools:|\\[TOOL_CALL_DISPATCHED:[^\\]]*\\]|\\[(Completed|Failed):\\s*[^\\]]+\\].*|ACTIVE APP:.*|TOP:.*|MAIN:.*|BOT:.*|TOP BAR:.*|MAIN SCREEN:.*|BOTTOM / INPUT BAR:.*|Key Targets:.*|SCREEN OBSERVATION \\(.*)\\s*$"
    )
    private val RAW_NODE_LINE = Regex("(?m)^\\s*\\[\\d+\\][^\\n]*<(TAP|TAP/HOLD|BTN|3-DOT|INPUT|TOGGLE|FAB|TXT|AVATAR|PWD)>.*$")

    fun isDiagnosticDumpRequested(userGoal: String): Boolean {
        val low = userGoal.lowercase()
        return low.contains("raw screen dump") ||
            low.contains("accessibility dump") ||
            low.contains("ui tree") ||
            low.contains("raw ui") ||
            low.contains("diagnostic dump")
    }

    fun hasProtocolReply(raw: String): Boolean {
        val m = REPLY_ENVELOPE.find(raw)
        return m != null && m.groupValues[1].trim().isNotEmpty()
    }

    fun stripReasoningTags(raw: String, allowRawDiagnostics: Boolean = false): String {
        val base = REPLY_ENVELOPE.find(raw)?.groupValues?.getOrNull(1)?.trim()
            ?: OPEN_REPLY_TAG.find(raw)?.groupValues?.getOrNull(1)?.trim()
            ?: raw

        var cleaned = base
            .replace(CLOSED_THINK_TAG, "")
            .replace(UNCLOSED_THINK_TAG, "")

        if (!allowRawDiagnostics) {
            cleaned = cleaned
                .replace(RAW_UI_TREE_BLOCK, "")
                .replace(RAW_TOOL_LOG_LINE, "")
                .replace(RAW_NODE_LINE, "")
        }

        return cleaned
            .replace(Regex("\n{3,}"), "\n\n")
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
        fallback: String = "Task check complete. Please let me know if you need anything else.",
        allowRawDiagnostics: Boolean = false
    ): String {
        val cleaned = stripReasoningTags(raw, allowRawDiagnostics = allowRawDiagnostics)
        return if (cleaned.isBlank()) fallback else cleaned
    }
}
