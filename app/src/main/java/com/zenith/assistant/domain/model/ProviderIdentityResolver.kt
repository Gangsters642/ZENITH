package com.zenith.assistant.domain.model

/**
 * Resolves user-friendly AI provider brands, clean model names, and connection labels
 * from saved ProviderProfile metadata — never surfacing raw "OpenAI-Compatible" labels
 * when the underlying brand can be accurately identified.
 */
enum class ProviderBrand(val label: String, val monogram: String) {
    DEEPSEEK("DeepSeek", "DS"),
    MINIMAX("MiniMax", "MM"),
    CLAUDE("Claude", "CL"),
    OPENAI("OpenAI", "OA"),
    GEMINI("Gemini", "GM"),
    GROQ("Groq", "GQ"),
    MISTRAL("Mistral", "MS"),
    XAI("xAI", "xA"),
    TOGETHER("Together AI", "TG"),
    CEREBRAS("Cerebras", "CB"),
    OPENROUTER("OpenRouter", "OR"),
    OFFLINE("Offline Mode", "OF"),
    CUSTOM("Custom AI", "AI")
}

data class ResolvedProviderIdentity(
    val brand: ProviderBrand,
    val providerName: String,
    val modelDisplayName: String,
    val connectionLabel: String,
    val isConnected: Boolean,
    val isError: Boolean
)

object ProviderIdentityResolver {

    fun resolve(profile: ProviderProfile): ResolvedProviderIdentity {
        val brand = resolveBrand(profile)
        val modelLabel = formatModelName(profile.modelName, brand)
        val (connLabel, connected, isErr) = formatConnectionStatus(profile)

        val customFriendly = profile.displayName.trim()
        val isGenericName = customFriendly.isBlank() ||
            customFriendly.equals("OpenAI-Compatible", ignoreCase = true) ||
            customFriendly.equals("Custom Provider", ignoreCase = true) ||
            customFriendly.equals("OpenAI Compatible", ignoreCase = true)

        val providerName = if (brand != ProviderBrand.CUSTOM) {
            brand.label
        } else if (!isGenericName) {
            customFriendly
        } else {
            brand.label
        }

        return ResolvedProviderIdentity(
            brand = brand,
            providerName = providerName,
            modelDisplayName = modelLabel,
            connectionLabel = connLabel,
            isConnected = connected,
            isError = isErr
        )
    }

    fun resolveBrand(profile: ProviderProfile): ProviderBrand {
        if (profile.providerType == ProviderType.MOCK || profile.providerType.protocol == ProviderProtocol.MOCK_OFFLINE) {
            return ProviderBrand.OFFLINE
        }

        val combined = listOf(profile.modelName, profile.baseUrl, profile.displayName)
            .joinToString(" ")
            .lowercase()

        // 1. Detect directly from model/URL/custom name first (handles OpenAI-compatible relays accurately)
        when {
            combined.contains("deepseek") -> return ProviderBrand.DEEPSEEK
            combined.contains("minimax") || combined.contains("abab") -> return ProviderBrand.MINIMAX
            combined.contains("claude") || combined.contains("anthropic") -> return ProviderBrand.CLAUDE
            combined.contains("gemini") || combined.contains("generativelanguage.googleapis") -> return ProviderBrand.GEMINI
            combined.contains("gpt-") || combined.contains("chatgpt") || combined.contains("openai.com") ||
                Regex("\\bo[134](-mini|-preview)?\\b").containsMatchIn(combined) -> return ProviderBrand.OPENAI
            combined.contains("groq.com") || combined.contains("groq") -> return ProviderBrand.GROQ
            combined.contains("mistral") || combined.contains("mixtral") -> return ProviderBrand.MISTRAL
            combined.contains("grok") || combined.contains("api.x.ai") -> return ProviderBrand.XAI
            combined.contains("cerebras") -> return ProviderBrand.CEREBRAS
            combined.contains("together.xyz") || combined.contains("together") -> return ProviderBrand.TOGETHER
            combined.contains("openrouter") -> return ProviderBrand.OPENROUTER
        }

        // 2. Fallback to explicit ProviderType enum when non-generic
        return when (profile.providerType.name) {
            "DEEPSEEK" -> ProviderBrand.DEEPSEEK
            "OPENAI" -> ProviderBrand.OPENAI
            "GEMINI", "GOOGLE_GEMINI" -> ProviderBrand.GEMINI
            "ANTHROPIC", "CLAUDE" -> ProviderBrand.CLAUDE
            "GROQ" -> ProviderBrand.GROQ
            "MISTRAL_AI" -> ProviderBrand.MISTRAL
            "XAI" -> ProviderBrand.XAI
            "TOGETHER_AI" -> ProviderBrand.TOGETHER
            "CEREBRAS" -> ProviderBrand.CEREBRAS
            "OPENROUTER" -> ProviderBrand.OPENROUTER
            else -> ProviderBrand.CUSTOM
        }
    }

    fun formatModelName(rawModel: String, brand: ProviderBrand): String {
        val cleaned = rawModel.trim()
        if (cleaned.isBlank()) return "Default Model"
        if (brand == ProviderBrand.OFFLINE) return "Local Mock"

        // Strip vendor prefix like "deepseek/deepseek-v4-flash" or "anthropic/claude-3.5-sonnet"
        val core = cleaned.substringAfterLast('/').trim()
        if (core.isBlank()) return cleaned

        val tokens = core.split('-', '_').filter { it.isNotBlank() }
        val formatted = tokens.joinToString(" ") { token ->
            val low = token.lowercase()
            when {
                low == "gpt" -> "GPT"
                low == "ai" -> "AI"
                low == "pro" -> "Pro"
                low == "flash" -> "Flash"
                low == "mini" -> "Mini"
                low == "nano" -> "Nano"
                low == "ultra" -> "Ultra"
                low == "lite" -> "Lite"
                low == "haiku" -> "Haiku"
                low == "sonnet" -> "Sonnet"
                low == "opus" -> "Opus"
                low == "deepseek" -> "DeepSeek"
                low == "minimax" -> "MiniMax"
                low == "chatgpt" -> "ChatGPT"
                low == "llama" -> "Llama"
                low == "qwen" -> "Qwen"
                low == "grok" -> "Grok"
                low == "gemini" -> "Gemini"
                low == "claude" -> "Claude"
                Regex("^v\\d+(\\.\\d+)*$").matches(low) -> low.uppercase()
                Regex("^m\\d+(\\.\\d+)*$").matches(low) -> low.uppercase()
                Regex("^r\\d+(\\.\\d+)*$").matches(low) -> low.uppercase()
                Regex("^\\d+[a-z]$").matches(low) -> low.uppercase()
                else -> token.replaceFirstChar { it.uppercase() }
            }
        }
        return formatted.ifBlank { core }
    }

    fun formatStatusLabel(profile: ProviderProfile?): String {
        if (profile == null) return "No AI Provider Active"
        val id = resolve(profile)
        return if (id.brand == ProviderBrand.OFFLINE) {
            "Offline • Local Mode"
        } else {
            "${id.providerName} • ${id.modelDisplayName}"
        }
    }

    private fun formatConnectionStatus(profile: ProviderProfile): Triple<String, Boolean, Boolean> {
        if (!profile.enabled) return Triple("Disabled", false, false)
        return when (profile.connectionStatus) {
            ConnectionStatus.CONNECTED -> Triple("Connected", true, false)
            ConnectionStatus.UNTESTED -> Triple("Ready", false, false)
            ConnectionStatus.INVALID_API_KEY -> Triple("Invalid Key", false, true)
            ConnectionStatus.INVALID_ENDPOINT -> Triple("Invalid URL", false, true)
            ConnectionStatus.MODEL_NOT_FOUND -> Triple("Model Missing", false, true)
            ConnectionStatus.RATE_LIMITED -> Triple("Rate Limited", false, true)
            ConnectionStatus.NETWORK_ERROR -> Triple("Network Error", false, true)
            ConnectionStatus.UNSUPPORTED_FORMAT -> Triple("Format Error", false, true)
            ConnectionStatus.UNKNOWN_ERROR -> Triple("Error", false, true)
        }
    }
}
