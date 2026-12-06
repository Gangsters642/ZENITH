package com.zenith.assistant.domain.model

enum class AIProviderType(val displayName: String) {
    MOCK("Mock Provider (Offline)"),
    API("Custom OpenAI-Compatible API")
}

enum class VoiceLanguage(val label: String, val localeTag: String) {
    ENGLISH_US("English (US)", "en-US"),
    HINDI_IN("Hindi (India)", "hi-IN"),
    URDU_PK("Urdu (Pakistan)", "ur-PK")
}

enum class ZenithThemeStyle(val displayName: String) {
    NEON_CYAN("Neon Cyan"),
    ELECTRIC_BLUE("Electric Blue"),
    QUANTUM_PURPLE("Quantum Purple")
}

data class AppSettings(
    val providerType: AIProviderType = AIProviderType.MOCK,
    val apiEndpoint: String = "https://api.openai.com/v1/chat/completions",
    val modelName: String = "gpt-4o-mini",
    val apiKey: String = "",
    val voiceLanguage: VoiceLanguage = VoiceLanguage.ENGLISH_US,
    val ttsSpeechRate: Float = 1.0f,
    val themeStyle: ZenithThemeStyle = ZenithThemeStyle.NEON_CYAN
)
