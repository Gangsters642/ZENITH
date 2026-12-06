package com.zenith.assistant.di

import android.content.Context
import com.zenith.assistant.ai.AIProviderRouter
import com.zenith.assistant.ai.ApiAIProvider
import com.zenith.assistant.ai.MockAIProvider
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.speech.SpeechRecognitionManager
import com.zenith.assistant.speech.TextToSpeechManager

class ZenithContainer(appContext: Context) {
    val settingsRepository = SettingsRepository(appContext)
    private val mockAIProvider = MockAIProvider()
    private val apiAIProvider = ApiAIProvider()
    private val aiProviderRouter = AIProviderRouter(mockAIProvider, apiAIProvider)

    val chatRepository = ChatRepository(aiProviderRouter)
    val speechRecognitionManager = SpeechRecognitionManager(appContext)
    val textToSpeechManager = TextToSpeechManager(appContext)

    fun release() {
        speechRecognitionManager.destroy()
        textToSpeechManager.shutdown()
    }
}
