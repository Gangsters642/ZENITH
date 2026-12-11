package com.zenith.assistant.data

import com.zenith.assistant.security.KeystoreSecretBox

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.BrainLanguage
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ResponseStyle
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.zenithDataStore: DataStore<Preferences> by preferencesDataStore(name = "zenith_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val ACTIVE_PROVIDER_ID = stringPreferencesKey("active_provider_id")
        val CONNECTION_MODE = stringPreferencesKey("connection_mode")
        val FALLBACK_ENABLED = booleanPreferencesKey("fallback_enabled")
        val VOICE_LANGUAGE = stringPreferencesKey("voice_language")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val THEME_STYLE = stringPreferencesKey("theme_style")
        val CUSTOM_SYSTEM_PROMPT = stringPreferencesKey("custom_system_prompt")
        val PREFERRED_LANGUAGE = stringPreferencesKey("preferred_language")
        val RESPONSE_STYLE = stringPreferencesKey("response_style")
        val MEMORY_ENABLED = booleanPreferencesKey("memory_enabled")
        val CONTEXT_MESSAGE_LIMIT = intPreferencesKey("context_message_limit")
        val AUTOMATION_ENABLED = booleanPreferencesKey("automation_enabled")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val CONTINUOUS_VOICE_MODE = booleanPreferencesKey("continuous_voice_mode")
        val ELEVENLABS_ENABLED = booleanPreferencesKey("elevenlabs_enabled")
        val ELEVENLABS_API_KEY = stringPreferencesKey("elevenlabs_api_key")
        val ELEVENLABS_VOICE_ID = stringPreferencesKey("elevenlabs_voice_id")
        val ELEVENLABS_MODEL_ID = stringPreferencesKey("elevenlabs_model_id")
        val FLOATING_BUBBLE_ENABLED = booleanPreferencesKey("floating_bubble_enabled")
    }

    val settingsFlow: Flow<AppSettings> = context.zenithDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> readFromPrefs(prefs) }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.zenithDataStore.edit { prefs ->
            val current = readFromPrefs(prefs)
            val updated = transform(current)
            prefs[Keys.ACTIVE_PROVIDER_ID] = updated.activeProviderId
            prefs[Keys.CONNECTION_MODE] = updated.connectionMode.name
            prefs[Keys.FALLBACK_ENABLED] = updated.fallbackEnabled
            prefs[Keys.VOICE_LANGUAGE] = updated.voiceLanguage.name
            prefs[Keys.TTS_SPEECH_RATE] = updated.ttsSpeechRate.coerceIn(0.5f, 2.0f)
            prefs[Keys.THEME_STYLE] = updated.themeStyle.name
            prefs[Keys.CUSTOM_SYSTEM_PROMPT] = updated.customSystemPrompt
            prefs[Keys.PREFERRED_LANGUAGE] = updated.preferredLanguage.name
            prefs[Keys.RESPONSE_STYLE] = updated.responseStyle.name
            prefs[Keys.MEMORY_ENABLED] = updated.memoryEnabled
            prefs[Keys.CONTEXT_MESSAGE_LIMIT] = updated.contextMessageLimit.coerceIn(4, 30)
            prefs[Keys.AUTOMATION_ENABLED] = updated.automationEnabled
            prefs[Keys.WAKE_WORD_ENABLED] = updated.wakeWordEnabled
            prefs[Keys.CONTINUOUS_VOICE_MODE] = updated.continuousVoiceMode
            prefs[Keys.ELEVENLABS_ENABLED] = updated.elevenLabsEnabled
            prefs[Keys.ELEVENLABS_API_KEY] = KeystoreSecretBox.encrypt(updated.elevenLabsApiKey.trim())
            prefs[Keys.ELEVENLABS_VOICE_ID] = updated.elevenLabsVoiceId.trim()
            prefs[Keys.ELEVENLABS_MODEL_ID] = updated.elevenLabsModelId.trim().ifEmpty { "eleven_multilingual_v2" }
            prefs[Keys.FLOATING_BUBBLE_ENABLED] = updated.floatingBubbleEnabled
        }
    }

    private fun readFromPrefs(prefs: Preferences): AppSettings {
        return AppSettings(
            activeProviderId = prefs[Keys.ACTIVE_PROVIDER_ID] ?: "",
            connectionMode = prefs[Keys.CONNECTION_MODE]
                ?.let { runCatching { ConnectionMode.valueOf(it) }.getOrNull() }
                ?: ConnectionMode.DIRECT_API,
            fallbackEnabled = prefs[Keys.FALLBACK_ENABLED] ?: false,
            voiceLanguage = prefs[Keys.VOICE_LANGUAGE]
                ?.let { runCatching { VoiceLanguage.valueOf(it) }.getOrNull() }
                ?: VoiceLanguage.ENGLISH_US,
            ttsSpeechRate = prefs[Keys.TTS_SPEECH_RATE] ?: 1.0f,
            themeStyle = prefs[Keys.THEME_STYLE]
                ?.let { runCatching { ZenithThemeStyle.valueOf(it) }.getOrNull() }
                ?: ZenithThemeStyle.NEON_CYAN,
            customSystemPrompt = prefs[Keys.CUSTOM_SYSTEM_PROMPT] ?: "",
            preferredLanguage = prefs[Keys.PREFERRED_LANGUAGE]
                ?.let { runCatching { BrainLanguage.valueOf(it) }.getOrNull() }
                ?: BrainLanguage.AUTO,
            responseStyle = prefs[Keys.RESPONSE_STYLE]
                ?.let { runCatching { ResponseStyle.valueOf(it) }.getOrNull() }
                ?: ResponseStyle.BALANCED,
            memoryEnabled = prefs[Keys.MEMORY_ENABLED] ?: true,
            contextMessageLimit = (prefs[Keys.CONTEXT_MESSAGE_LIMIT] ?: 16).coerceIn(4, 30),
            automationEnabled = prefs[Keys.AUTOMATION_ENABLED] ?: true,
            wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: false,
            continuousVoiceMode = prefs[Keys.CONTINUOUS_VOICE_MODE] ?: true,
            elevenLabsEnabled = prefs[Keys.ELEVENLABS_ENABLED] ?: false,
            elevenLabsApiKey = KeystoreSecretBox.decrypt(prefs[Keys.ELEVENLABS_API_KEY] ?: ""),
            elevenLabsVoiceId = prefs[Keys.ELEVENLABS_VOICE_ID] ?: "",
            elevenLabsModelId = prefs[Keys.ELEVENLABS_MODEL_ID] ?: "eleven_multilingual_v2",
            floatingBubbleEnabled = prefs[Keys.FLOATING_BUBBLE_ENABLED] ?: true
        )
    }
}
