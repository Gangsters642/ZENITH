package com.zenith.assistant.domain.model

import java.util.UUID

enum class ConnectionMode(val displayName: String, val badgeLabel: String) {
    DIRECT_API("DIRECT AI APIs", "DIRECT API MODE"),
    CLOUDFLARE_GATEWAY("CLOUDFLARE GATEWAY", "CLOUDFLARE GATEWAY MODE")
}

enum class AuthMethod(val displayName: String, val defaultParamName: String) {
    BEARER_TOKEN("Bearer Token", "Authorization"),
    API_KEY_HEADER("API Key Header", "x-api-key"),
    QUERY_PARAMETER("Query Parameter (?key=)", "key"),
    NO_AUTH("No Auth", ""),
    CUSTOM_AUTH("Custom Auth", "Authorization")
}

enum class ConnectionStatus(val label: String) {
    UNTESTED("UNTESTED"),
    CONNECTED("CONNECTED"),
    INVALID_API_KEY("INVALID API KEY"),
    INVALID_ENDPOINT("INVALID ENDPOINT"),
    MODEL_NOT_FOUND("MODEL NOT FOUND"),
    RATE_LIMITED("RATE LIMITED"),
    NETWORK_ERROR("NETWORK ERROR"),
    UNSUPPORTED_FORMAT("UNSUPPORTED FORMAT"),
    UNKNOWN_ERROR("PROVIDER ERROR")
}

enum class ProviderProtocol {
    OPENAI_COMPATIBLE,
    GEMINI_NATIVE,
    ANTHROPIC_NATIVE,
    MOCK_OFFLINE
}

enum class ProviderType(
    val displayName: String,
    val protocol: ProviderProtocol,
    val defaultBaseUrl: String,
    val defaultEndpointPath: String,
    val defaultModel: String,
    val defaultAuthMethod: AuthMethod,
    val defaultAuthHeaderName: String
) {
    DEEPSEEK(
        displayName = "DeepSeek",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "deepseek-chat",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    OPENAI(
        displayName = "OpenAI",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "gpt-4o-mini",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    GOOGLE_GEMINI(
        displayName = "Google Gemini",
        protocol = ProviderProtocol.GEMINI_NATIVE,
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultEndpointPath = "/models/{model}:generateContent",
        defaultModel = "gemini-2.5-flash",
        defaultAuthMethod = AuthMethod.API_KEY_HEADER,
        defaultAuthHeaderName = "x-goog-api-key"
    ),
    ANTHROPIC_CLAUDE(
        displayName = "Anthropic Claude",
        protocol = ProviderProtocol.ANTHROPIC_NATIVE,
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultEndpointPath = "/messages",
        defaultModel = "claude-sonnet-4-5",
        defaultAuthMethod = AuthMethod.API_KEY_HEADER,
        defaultAuthHeaderName = "x-api-key"
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "deepseek/deepseek-chat",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    GROQ(
        displayName = "Groq",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "llama-3.3-70b-versatile",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    TOGETHER_AI(
        displayName = "Together AI",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.together.xyz/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "meta-llama/Llama-3.3-70B-Instruct-Turbo",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    MISTRAL_AI(
        displayName = "Mistral AI",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.mistral.ai/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "mistral-small-latest",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    CEREBRAS(
        displayName = "Cerebras",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.cerebras.ai/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "llama-3.3-70b",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    XAI(
        displayName = "xAI",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.x.ai/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "grok-3-mini",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    OPENAI_COMPATIBLE(
        displayName = "OpenAI-Compatible",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://api.example.com/v1",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    CUSTOM(
        displayName = "Custom Provider",
        protocol = ProviderProtocol.OPENAI_COMPATIBLE,
        defaultBaseUrl = "https://",
        defaultEndpointPath = "/chat/completions",
        defaultModel = "",
        defaultAuthMethod = AuthMethod.BEARER_TOKEN,
        defaultAuthHeaderName = "Authorization"
    ),
    MOCK(
        displayName = "Mock / Offline",
        protocol = ProviderProtocol.MOCK_OFFLINE,
        defaultBaseUrl = "local://mock",
        defaultEndpointPath = "",
        defaultModel = "mock-offline",
        defaultAuthMethod = AuthMethod.NO_AUTH,
        defaultAuthHeaderName = ""
    )
}

data class ProviderProfile(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val providerType: ProviderType,
    val connectionMode: ConnectionMode = ConnectionMode.DIRECT_API,
    val baseUrl: String,
    val endpointPath: String,
    val modelName: String,
    val authMethod: AuthMethod = providerType.defaultAuthMethod,
    val authHeaderOrParamName: String = providerType.defaultAuthHeaderName,
    val customHeadersJson: String = "{}",
    val customConfigJson: String = "{\"temperature\":0.65,\"max_tokens\":1024}",
    val connectionStatus: ConnectionStatus = ConnectionStatus.UNTESTED,
    val lastStatusDetail: String? = null,
    val enabled: Boolean = true,
    val isDefault: Boolean = false,
    val fallbackPriority: Int = 0, // 0 = not in fallback chain; 1+ = fallback order
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
