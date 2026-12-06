package com.zenith.assistant.ai

object DeepSeekUrlResolver {

    /**
     * Resolves a user-supplied Base URL into a Chat Completions endpoint without
     * inventing a host or appending duplicate /chat/completions segments.
     */
    fun resolveChatCompletionsUrl(rawBaseUrl: String): Result<String> {
        val trimmed = rawBaseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return Result.failure(
                IllegalStateException("Base URL is empty. Enter your DeepSeek Base URL in Settings.")
            )
        }
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) {
            return Result.failure(
                IllegalArgumentException("Base URL must start with https:// or http://")
            )
        }

        val lower = trimmed.lowercase()
        val resolved = when {
            lower.endsWith("/chat/completions") -> trimmed
            else -> "$trimmed/chat/completions"
        }
        return Result.success(resolved)
    }
}
