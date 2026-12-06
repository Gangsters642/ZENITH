package com.zenith.assistant.di

import android.content.Context
import com.zenith.assistant.ai.AIProviderRouter
import com.zenith.assistant.ai.DeepSeekAIProvider
import com.zenith.assistant.ai.MockAIProvider
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.data.local.ZenithDatabase
import com.zenith.assistant.memory.MemoryExtractor
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.speech.SpeechRecognitionManager
import com.zenith.assistant.speech.TextToSpeechManager

class ZenithContainer(appContext: Context) {
    val database = ZenithDatabase.getInstance(appContext)
    val settingsRepository = SettingsRepository(appContext)

    private val mockAIProvider = MockAIProvider()
    private val deepSeekAIProvider = DeepSeekAIProvider()
    val aiProviderRouter = AIProviderRouter(
        mockProvider = mockAIProvider,
        deepSeekProvider = deepSeekAIProvider
    )

    val memoryExtractor = MemoryExtractor()
    val memoryManager = MemoryManager(database.memoryDao(), memoryExtractor)

    // Memory injection into AI prompt stays disabled until DeepSeek brain is verified on-device
    val chatRepository = ChatRepository(
        aiProvider = aiProviderRouter,
        conversationDao = database.conversationDao(),
        memoryManager = memoryManager,
        memoryExtractor = memoryExtractor,
        injectMemoryIntoPrompt = false
    )

    val speechRecognitionManager = SpeechRecognitionManager(appContext)
    val textToSpeechManager = TextToSpeechManager(appContext)

    fun release() {
        speechRecognitionManager.destroy()
        textToSpeechManager.shutdown()
    }
}
