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

enum class BrainLanguage(val displayName: String, val instruction: String) {
    AUTO("Auto (Match User)", "Match the language and script the owner uses in their message (English, Roman Urdu, Urdu, Hindi, or mixed)."),
    ENGLISH("English", "Respond primarily in clear, natural English unless the owner explicitly asks for another language."),
    ROMAN_URDU("Roman Urdu", "Respond primarily in natural Roman Urdu (conversational Pakistani/Hindustani style in Latin script)."),
    URDU("Urdu", "Respond primarily in natural Urdu script."),
    HINDI("Hindi", "Respond primarily in natural Hindi."),
    HINGLISH("Hinglish", "Respond primarily in natural conversational Hinglish.")
}

enum class ResponseStyle(val displayName: String, val instruction: String) {
    BALANCED("Balanced", "Keep answers clear, well-structured, and proportional to the question."),
    CONCISE("Concise", "Keep answers short, direct, and to the point without unnecessary filler."),
    DETAILED("Detailed", "Give thorough, step-by-step explanations when helpful."),
    CASUAL("Friendly & Casual", "Use a warm, relaxed, peer-like conversational tone.")
}

data class AppSettings(
    val activeProviderId: String = "",
    val connectionMode: ConnectionMode = ConnectionMode.DIRECT_API,
    val fallbackEnabled: Boolean = false,
    val voiceLanguage: VoiceLanguage = VoiceLanguage.ENGLISH_US,
    val ttsSpeechRate: Float = 1.0f,
    val themeStyle: ZenithThemeStyle = ZenithThemeStyle.NEON_CYAN,
    val customSystemPrompt: String = "",
    val preferredLanguage: BrainLanguage = BrainLanguage.AUTO,
    val responseStyle: ResponseStyle = ResponseStyle.BALANCED,
    val memoryEnabled: Boolean = true,
    val contextMessageLimit: Int = 16,
    val automationEnabled: Boolean = true,
    val wakeWordEnabled: Boolean = false,
    val continuousVoiceMode: Boolean = true,
    val elevenLabsEnabled: Boolean = false,
    val elevenLabsApiKey: String = "",
    val elevenLabsVoiceId: String = "",
    val elevenLabsModelId: String = "eleven_multilingual_v2",
    val floatingBubbleEnabled: Boolean = true
)
