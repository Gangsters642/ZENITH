package com.zenith.assistant.di

import android.content.Context
import com.zenith.assistant.ai.AIGatewayManager
import com.zenith.assistant.brain.ZenithBrainCore
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.data.local.ZenithDatabase
import com.zenith.assistant.memory.MemoryExtractor
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.security.AndroidKeystoreApiKeyVault
import com.zenith.assistant.speech.SpeechRecognitionManager
import com.zenith.assistant.remote.RemoteConfigRepository
import com.zenith.assistant.speech.TextToSpeechManager
import com.zenith.assistant.update.ApkDownloader
import com.zenith.assistant.update.ApkInstaller
import com.zenith.assistant.update.ApkVerifier
import com.zenith.assistant.update.GitHubReleaseService

class ZenithContainer(appContext: Context) {
    val appContext: Context = appContext.applicationContext
    val gitHubReleaseService = GitHubReleaseService()
    val apkDownloader = ApkDownloader(appContext)
    val apkVerifier = ApkVerifier(appContext)
    val apkInstaller = ApkInstaller(appContext)
    val remoteConfigRepository = RemoteConfigRepository()

    val database = ZenithDatabase.getInstance(appContext)
    val settingsRepository = SettingsRepository(appContext)
    val apiKeyVault = AndroidKeystoreApiKeyVault(appContext)
    val providerRepository = ProviderRepository(database.providerProfileDao(), apiKeyVault)
    val aiGatewayManager = AIGatewayManager(providerRepository)

    val memoryExtractor = MemoryExtractor()
    val memoryManager = MemoryManager(database.memoryDao(), memoryExtractor)
    val brainCore = ZenithBrainCore(memoryManager, memoryExtractor)

    val chatRepository = ChatRepository(
        aiProvider = aiGatewayManager,
        conversationDao = database.conversationDao(),
        memoryManager = memoryManager,
        memoryExtractor = memoryExtractor,
        injectMemoryIntoPrompt = true,
        brainCore = brainCore
    )

    val speechRecognitionManager = SpeechRecognitionManager(appContext)
    val textToSpeechManager = TextToSpeechManager(appContext)

    fun release() {
        speechRecognitionManager.destroy()
        textToSpeechManager.shutdown()
    }
}
