package com.zenith.assistant.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.zenith.assistant.domain.model.AIProviderType
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.zenithDataStore: DataStore<Preferences> by preferencesDataStore(name = "zenith_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val PROVIDER_TYPE = stringPreferencesKey("provider_type")
        val API_ENDPOINT = stringPreferencesKey("api_endpoint")
        val MODEL_NAME = stringPreferencesKey("model_name")
        val API_KEY = stringPreferencesKey("api_key")
        val VOICE_LANGUAGE = stringPreferencesKey("voice_language")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val THEME_STYLE = stringPreferencesKey("theme_style")
    }

    val settingsFlow: Flow<AppSettings> = context.zenithDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            AppSettings(
                providerType = prefs[Keys.PROVIDER_TYPE]
                    ?.let { runCatching { AIProviderType.valueOf(it) }.getOrNull() }
                    ?: AIProviderType.MOCK,
                apiEndpoint = prefs[Keys.API_ENDPOINT] ?: "https://api.openai.com/v1/chat/completions",
                modelName = prefs[Keys.MODEL_NAME] ?: "gpt-4o-mini",
                apiKey = prefs[Keys.API_KEY] ?: "",
                voiceLanguage = prefs[Keys.VOICE_LANGUAGE]
                    ?.let { runCatching { VoiceLanguage.valueOf(it) }.getOrNull() }
                    ?: VoiceLanguage.ENGLISH_US,
                ttsSpeechRate = prefs[Keys.TTS_SPEECH_RATE] ?: 1.0f,
                themeStyle = prefs[Keys.THEME_STYLE]
                    ?.let { runCatching { ZenithThemeStyle.valueOf(it) }.getOrNull() }
                    ?: ZenithThemeStyle.NEON_CYAN
            )
        }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.zenithDataStore.edit { prefs ->
            val current = AppSettings(
                providerType = prefs[Keys.PROVIDER_TYPE]
                    ?.let { runCatching { AIProviderType.valueOf(it) }.getOrNull() }
                    ?: AIProviderType.MOCK,
                apiEndpoint = prefs[Keys.API_ENDPOINT] ?: "https://api.openai.com/v1/chat/completions",
                modelName = prefs[Keys.MODEL_NAME] ?: "gpt-4o-mini",
                apiKey = prefs[Keys.API_KEY] ?: "",
                voiceLanguage = prefs[Keys.VOICE_LANGUAGE]
                    ?.let { runCatching { VoiceLanguage.valueOf(it) }.getOrNull() }
                    ?: VoiceLanguage.ENGLISH_US,
                ttsSpeechRate = prefs[Keys.TTS_SPEECH_RATE] ?: 1.0f,
                themeStyle = prefs[Keys.THEME_STYLE]
                    ?.let { runCatching { ZenithThemeStyle.valueOf(it) }.getOrNull() }
                    ?: ZenithThemeStyle.NEON_CYAN
            )
            val updated = transform(current)
            prefs[Keys.PROVIDER_TYPE] = updated.providerType.name
            prefs[Keys.API_ENDPOINT] = updated.apiEndpoint
            prefs[Keys.MODEL_NAME] = updated.modelName
            prefs[Keys.API_KEY] = updated.apiKey
            prefs[Keys.VOICE_LANGUAGE] = updated.voiceLanguage.name
            prefs[Keys.TTS_SPEECH_RATE] = updated.ttsSpeechRate.coerceIn(0.5f, 2.0f)
            prefs[Keys.THEME_STYLE] = updated.themeStyle.name
        }
    }
}
