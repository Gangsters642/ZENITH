package com.zenith.assistant.brain.tools

import android.content.Context
import com.zenith.assistant.voice.GroqWhisperSttEngine

/**
 * Unified API Hub for ZENITH's external tool ecosystem.
 * Stores optional free-tier API keys cleanly in private SharedPreferences
 * and synchronizes Groq key directly with GroqWhisperSttEngine.
 */
object ZenithApiHub {

    private const val PREF_NAME = "zenith_pro_api_hub"

    const val SERVICE_GROQ = "groq"
    const val SERVICE_GEMINI = "gemini"
    const val SERVICE_TAVILY = "tavily"
    const val SERVICE_YOUTUBE = "youtube"
    const val SERVICE_MCP_URL = "mcp_url"

    private val ALLOWED_SERVICES = setOf(
        SERVICE_GROQ,
        SERVICE_GEMINI,
        SERVICE_TAVILY,
        SERVICE_YOUTUBE,
        SERVICE_MCP_URL
    )

    fun saveKey(context: Context, rawService: String, rawValue: String): Result<String> {
        val service = normalizeServiceName(rawService)
            ?: return Result.failure(
                IllegalArgumentException(
                    "Unknown service '$rawService'. Supported: groq, gemini, tavily, youtube, mcp_url"
                )
            )
        val value = rawValue.trim()
        if (value.isBlank()) {
            return Result.failure(IllegalArgumentException("Key/value cannot be empty."))
        }

        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(service, value)
            .apply()

        if (service == SERVICE_GROQ) {
            GroqWhisperSttEngine.saveGroqApiKey(context, value)
        }
        return Result.success(service)
    }

    fun getKey(context: Context, rawService: String): String {
        val service = normalizeServiceName(rawService) ?: return ""
        val stored = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(service, "")
            .orEmpty()
            .trim()
        if (stored.isNotBlank()) return stored
        if (service == SERVICE_GROQ) {
            return GroqWhisperSttEngine.getGroqApiKey(context)
        }
        return ""
    }

    fun clearKey(context: Context, rawService: String): Boolean {
        val service = normalizeServiceName(rawService) ?: return false
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(service)
            .apply()
        if (service == SERVICE_GROQ) {
            GroqWhisperSttEngine.saveGroqApiKey(context, "")
        }
        return true
    }

    fun getStatusReport(context: Context): String {
        fun state(svc: String): String =
            if (getKey(context, svc).isNotBlank()) "CONNECTED" else "NOT SET"

        return buildString {
            appendLine("ZENITH Pro Tool Ecosystem Status:")
            appendLine("- Open-Meteo Weather: READY (Zero-Key)")
            appendLine("- Open ER-API Currency: READY (Zero-Key)")
            appendLine("- Jina Clean Web Reader: READY (Zero-Key)")
            appendLine("- Wikipedia Instant Facts: READY (Zero-Key)")
            appendLine("- Android Deep-Link Launcher: READY (OS Native)")
            appendLine("- Groq Whisper STT & Fast Brain: ${state(SERVICE_GROQ)}")
            appendLine("- Gemini Vision Screen Eyes: ${state(SERVICE_GEMINI)}")
            appendLine("- Tavily AI Web Search: ${state(SERVICE_TAVILY)}")
            appendLine("- YouTube Data API v3: ${state(SERVICE_YOUTUBE)}")
            appendLine("- Custom MCP / Webhook URL: ${state(SERVICE_MCP_URL)}")
        }.trim()
    }

    fun normalizeServiceName(raw: String): String? {
        val s = raw.trim().lowercase()
        return when {
            s in ALLOWED_SERVICES -> s
            s.contains("groq") || s.contains("whisper") -> SERVICE_GROQ
            s.contains("gemini") || s.contains("vision") -> SERVICE_GEMINI
            s.contains("tavily") || s.contains("search") -> SERVICE_TAVILY
            s.contains("youtube") || s.contains("yt") -> SERVICE_YOUTUBE
            s.contains("mcp") || s.contains("webhook") -> SERVICE_MCP_URL
            else -> null
        }
    }
}
