package com.zenith.assistant.brain.tools

import org.json.JSONArray
import org.json.JSONObject

data class ParsedToolCall(
    val toolName: String,
    val args: JSONObject
)

data class ToolParseOutcome(
    val visibleTextWithoutTags: String,
    val toolCalls: List<ParsedToolCall>
)

object BrainToolCallParser {

    private val toolTagRegex = Regex(
        "<zenith_tool_call>\\s*([\\s\\S]*?)\\s*</zenith_tool_call>",
        setOf(RegexOption.IGNORE_CASE)
    )

    fun parse(rawModelOutput: String): ToolParseOutcome {
        val calls = mutableListOf<ParsedToolCall>()
        for (match in toolTagRegex.findAll(rawModelOutput)) {
            val payload = match.groupValues[1].trim()
            parsePayload(payload, calls)
        }
        val cleaned = toolTagRegex.replace(rawModelOutput, "").trim()
        return ToolParseOutcome(visibleTextWithoutTags = cleaned, toolCalls = calls)
    }

    private fun parsePayload(raw: String, out: MutableList<ParsedToolCall>) {
        if (raw.startsWith("[")) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { extractSingleCall(it, out) }
                }
            }
        } else {
            runCatching {
                val obj = JSONObject(raw)
                if (obj.has("calls")) {
                    val arr = obj.optJSONArray("calls")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { extractSingleCall(it, out) }
                        }
                    }
                } else {
                    extractSingleCall(obj, out)
                }
            }
        }
    }

    private fun extractSingleCall(obj: JSONObject, out: MutableList<ParsedToolCall>) {
        val name = obj.optString("tool").ifBlank { obj.optString("name") }.trim()
        if (name.isEmpty()) return
        val args = obj.optJSONObject("args")
            ?: obj.optJSONObject("arguments")
            ?: JSONObject()
        out.add(ParsedToolCall(toolName = name, args = args))
    }
}
