package com.zenith.assistant.memory

import com.zenith.assistant.domain.model.MemoryCategory

sealed class ExtractionResult {
    data object None : ExtractionResult()
    data class BlockedSensitive(val reason: String) : ExtractionResult()
    data class ForgetRequest(val targetQuery: String) : ExtractionResult()
    data class Candidate(
        val content: String,
        val category: MemoryCategory,
        val importance: Int,
        val tags: List<String>
    ) : ExtractionResult()
}

class MemoryExtractor {

    private val sensitivePatterns = listOf(
        Regex("\\b(password|passcode|pin code|otp|secret key|private key|cvv|credit card|debit card|bank account|ssn)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bsk-[A-Za-z0-9_-]{12,}\\b"),
        Regex("\\bAIza[0-9A-Za-z_-]{20,}\\b"),
        Regex("\\b(?:\\d[ -]*?){13,16}\\b")
    )

    fun isSensitive(text: String): Boolean {
        return sensitivePatterns.any { it.containsMatchIn(text) }
    }

    fun analyzeUserMessage(message: String): ExtractionResult {
        val cleaned = message.trim()
        if (cleaned.length < 8) return ExtractionResult.None

        if (isSensitive(cleaned)) {
            return ExtractionResult.BlockedSensitive(
                "Sensitive credentials or payment details are never stored in ZENITH Memory."
            )
        }

        val lower = cleaned.lowercase()

        // Explicit forget intent
        val forgetPrefixes = listOf("forget that ", "forget my ", "forget about ", "delete memory ")
        for (prefix in forgetPrefixes) {
            if (lower.startsWith(prefix)) {
                val target = cleaned.substring(prefix.length).trim().trimEnd('.')
                if (target.length >= 2) {
                    return ExtractionResult.ForgetRequest(target)
                }
            }
        }

        // Ignore pure questions unless explicitly prefixed with "remember"
        if (cleaned.endsWith("?") && !lower.startsWith("remember")) {
            return ExtractionResult.None
        }

        // Explicit save command
        val rememberPrefixes = listOf("remember that ", "remember ", "save this: ", "save this ", "note that ")
        for (prefix in rememberPrefixes) {
            if (lower.startsWith(prefix)) {
                val body = cleaned.substring(prefix.length).trim()
                if (body.length >= 4) {
                    val category = inferCategory(body)
                    return ExtractionResult.Candidate(
                        content = body,
                        category = category,
                        importance = 4,
                        tags = extractTags(body, category)
                    )
                }
            }
        }

        // Owner profile patterns
        Regex("^(?:my name is|call me)\\s+([A-Za-z0-9 ._-]{2,40})", RegexOption.IGNORE_CASE)
            .find(cleaned)?.let { match ->
                val name = match.groupValues[1].trim().trimEnd('.')
                return ExtractionResult.Candidate(
                    content = "Owner's preferred name is $name.",
                    category = MemoryCategory.OWNER_PROFILE,
                    importance = 5,
                    tags = listOf("name", "owner", name.lowercase())
                )
            }

        // Language / style preference patterns
        Regex("(?:my preferred language is|speak in|reply in|i prefer)\\s+(.{3,80})", RegexOption.IGNORE_CASE)
            .find(cleaned)?.let { match ->
                val pref = match.groupValues[1].trim().trimEnd('.')
                return ExtractionResult.Candidate(
                    content = "Owner prefers $pref.",
                    category = MemoryCategory.PREFERENCE,
                    importance = 4,
                    tags = extractTags(pref, MemoryCategory.PREFERENCE) + "preference"
                )
            }

        // Projects and goals patterns
        Regex("(?:i am building|i'm building|i am working on|my project is|my goal is)\\s+(.{4,120})", RegexOption.IGNORE_CASE)
            .find(cleaned)?.let { match ->
                val goal = match.groupValues[1].trim().trimEnd('.')
                return ExtractionResult.Candidate(
                    content = "Owner project/goal: $goal.",
                    category = MemoryCategory.PROJECTS_GOALS,
                    importance = 4,
                    tags = extractTags(goal, MemoryCategory.PROJECTS_GOALS) + "project"
                )
            }

        return ExtractionResult.None
    }

    private fun inferCategory(text: String): MemoryCategory {
        val lower = text.lowercase()
        return when {
            lower.contains("prefer") || lower.contains("language") || lower.contains("hinglish") || lower.contains("style") ->
                MemoryCategory.PREFERENCE
            lower.contains("project") || lower.contains("goal") || lower.contains("building") || lower.contains("plan") ->
                MemoryCategory.PROJECTS_GOALS
            lower.contains("my name") || lower.contains("call me") || lower.contains("i am a ") ->
                MemoryCategory.OWNER_PROFILE
            lower.contains("remind") || lower.contains("tomorrow") || lower.contains("meeting") || lower.contains("deadline") ->
                MemoryCategory.REMINDER_CONTEXT
            else -> MemoryCategory.IMPORTANT_FACT
        }
    }

    private fun extractTags(text: String, category: MemoryCategory): List<String> {
        val stopWords = setOf("the", "and", "for", "that", "this", "with", "from", "have", "owner", "prefers", "about", "into", "your")
        val words = text.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()
            .take(5)
        return (words + category.name.lowercase()).distinct()
    }
}
