package com.zenith.assistant.domain.model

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
    val activeProviderId: String = "",
    val connectionMode: ConnectionMode = ConnectionMode.DIRECT_API,
    val fallbackEnabled: Boolean = false,
    val voiceLanguage: VoiceLanguage = VoiceLanguage.ENGLISH_US,
    val ttsSpeechRate: Float = 1.0f,
    val themeStyle: ZenithThemeStyle = ZenithThemeStyle.NEON_CYAN
)
