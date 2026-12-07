package com.zenith.assistant.brain

import com.zenith.assistant.domain.model.MemoryCategory
import org.json.JSONObject

sealed class BrainMemoryAction {
    data class Save(
        val content: String,
        val category: MemoryCategory,
        val importance: Int,
        val tags: List<String>
    ) : BrainMemoryAction()

    data class Forget(
        val query: String
    ) : BrainMemoryAction()
}

data class ParsedBrainReply(
    val visibleText: String,
    val actions: List<BrainMemoryAction>
)

object BrainMemoryActionParser {

    private val blockRegex = Regex(
        "<zenith_memory>\\s*(\\{[\\s\\S]*?\\})\\s*</zenith_memory>",
        setOf(RegexOption.IGNORE_CASE)
    )

    fun parse(rawModelOutput: String): ParsedBrainReply {
        val actions = mutableListOf<BrainMemoryAction>()
        val matches = blockRegex.findAll(rawModelOutput)

        for (match in matches) {
            val jsonStr = match.groupValues[1].trim()
            parseActionsJson(jsonStr, actions)
        }

        val cleaned = blockRegex.replace(rawModelOutput, "").trim()
        val finalVisible = cleaned.ifEmpty { rawModelOutput.trim() }
        return ParsedBrainReply(visibleText = finalVisible, actions = actions)
    }

    private fun parseActionsJson(jsonStr: String, out: MutableList<BrainMemoryAction>) {
        runCatching {
            val root = JSONObject(jsonStr)
            val arr = root.optJSONArray("actions") ?: return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                when (obj.optString("op").trim().lowercase()) {
                    "save" -> {
                        val content = obj.optString("content").trim()
                        if (content.length >= 4) {
                            val category = parseCategory(obj.optString("category"))
                            val importance = obj.optInt("importance", 3).coerceIn(1, 5)
                            val tags = mutableListOf<String>()
                            val tagsArr = obj.optJSONArray("tags")
                            if (tagsArr != null) {
                                for (t in 0 until tagsArr.length()) {
                                    val tag = tagsArr.optString(t).trim()
                                    if (tag.isNotEmpty()) tags.add(tag)
                                }
                            }
                            out.add(BrainMemoryAction.Save(content, category, importance, tags))
                        }
                    }
                    "forget", "delete" -> {
                        val query = obj.optString("query").trim()
                        if (query.length >= 2) {
                            out.add(BrainMemoryAction.Forget(query))
                        }
                    }
                }
            }
        }
    }

    private fun parseCategory(raw: String): MemoryCategory {
        return when (raw.trim().uppercase()) {
            "OWNER_PROFILE", "PROFILE" -> MemoryCategory.OWNER_PROFILE
            "PREFERENCE", "PREFERENCES" -> MemoryCategory.PREFERENCE
            "IMPORTANT_FACT", "FACT" -> MemoryCategory.IMPORTANT_FACT
            "PROJECTS_GOALS", "PROJECT", "GOAL" -> MemoryCategory.PROJECTS_GOALS
            "CONVERSATION_SUMMARY", "SUMMARY" -> MemoryCategory.CONVERSATION_SUMMARY
            "REMINDER_CONTEXT", "REMINDER", "CONTEXT" -> MemoryCategory.REMINDER_CONTEXT
            else -> MemoryCategory.IMPORTANT_FACT
        }
    }
}
