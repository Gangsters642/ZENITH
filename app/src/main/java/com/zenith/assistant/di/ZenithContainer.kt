package com.zenith.assistant.di

import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.zenith.assistant.ai.AIGatewayManager
import com.zenith.assistant.automation.AutomationManager
import com.zenith.assistant.automation.DeviceControlManager
import com.zenith.assistant.automation.DirectCommsController
import com.zenith.assistant.routines.RoutineRepository
import com.zenith.assistant.voice.WakeWordController
import com.zenith.assistant.voice.ZenithVoiceOutputManager
import com.zenith.assistant.contacts.ZenithContactsManager
import com.zenith.assistant.device.DeviceIntelligenceManager
import com.zenith.assistant.web.ZenithWebSearchEngine
import com.zenith.assistant.brain.ZenithBrainCore
import com.zenith.assistant.brain.tools.ZenithAppToolsRegistrar
import com.zenith.assistant.brain.tools.ZenithToolRegistry
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.data.local.ZenithDatabase
import com.zenith.assistant.memory.MemoryExtractor
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.remote.RemoteConfigRepository
import com.zenith.assistant.security.AndroidKeystoreApiKeyVault
import com.zenith.assistant.speech.SpeechRecognitionManager
import com.zenith.assistant.speech.TextToSpeechManager
import com.zenith.assistant.update.ApkDownloader
import com.zenith.assistant.update.ApkInstaller
import com.zenith.assistant.update.ApkVerifier
import com.zenith.assistant.update.GitHubReleaseService

class ZenithContainer(appContext: Context) {
    val appContext: Context = appContext.applicationContext
    val gitHubReleaseService = GitHubReleaseService()
    val apkDownloader = ApkDownloader(this.appContext)
    val apkVerifier = ApkVerifier(this.appContext)
    val apkInstaller = ApkInstaller(this.appContext)
    val remoteConfigRepository = RemoteConfigRepository()

    val database = ZenithDatabase.getInstance(this.appContext)
    val settingsRepository = SettingsRepository(this.appContext)
    val apiKeyVault = AndroidKeystoreApiKeyVault(this.appContext)
    val providerRepository = ProviderRepository(database.providerProfileDao(), apiKeyVault)
    val aiGatewayManager = AIGatewayManager(providerRepository)

    val automationManager = AutomationManager(this.appContext, settingsRepository)
    val deviceControlManager = DeviceControlManager(this.appContext)
    val directCommsController = DirectCommsController(this.appContext)
    val routineRepository = RoutineRepository(this.appContext)
    val wakeWordController = WakeWordController(this.appContext, settingsRepository)
    val speechRecognitionManager = SpeechRecognitionManager(this.appContext)
    val textToSpeechManager = TextToSpeechManager(this.appContext)
    val voiceOutputManager = ZenithVoiceOutputManager(this.appContext)
    val webSearchEngine = ZenithWebSearchEngine()
    val contactsManager = ZenithContactsManager(this.appContext)
    val deviceIntelligence = DeviceIntelligenceManager(this.appContext)

    val memoryExtractor = MemoryExtractor()
    val memoryManager = MemoryManager(database.memoryDao(), memoryExtractor, database)

    val toolRegistry = ZenithToolRegistry()

    val brainCore = ZenithBrainCore(
        memoryManager = memoryManager,
        memoryExtractor = memoryExtractor,
        toolRegistry = toolRegistry
    )

    val chatRepository = ChatRepository(
        aiProvider = aiGatewayManager,
        conversationDao = database.conversationDao(),
        memoryManager = memoryManager,
        memoryExtractor = memoryExtractor,
        injectMemoryIntoPrompt = true,
        brainCore = brainCore
    )

    init {

        textToSpeechManager.elevenLabsSpeakDelegate = { spokenText ->
            val current = runBlocking { settingsRepository.settingsFlow.first() }
            if (current.elevenLabsEnabled && current.elevenLabsApiKey.isNotBlank() && current.elevenLabsVoiceId.isNotBlank()) {
                voiceOutputManager.speak(spokenText, current)
                true
            } else {
                false
            }
        }
        textToSpeechManager.elevenLabsStopDelegate = {
            voiceOutputManager.stop()
        }
        ZenithAppToolsRegistrar.registerAll(
            registry = toolRegistry,
            memoryManager = memoryManager,
            conversationDao = database.conversationDao(),
            chatRepository = chatRepository,
            settingsRepository = settingsRepository,
            providerRepository = providerRepository,
            aiGatewayManager = aiGatewayManager,
            ttsManager = textToSpeechManager,
            releaseService = gitHubReleaseService,
            automationGateway = automationManager,
            deviceControl = deviceControlManager,
            routineGateway = routineRepository,
            wakeWordGateway = wakeWordController,
            directCommsGateway = directCommsController,
            webSearchEngine = webSearchEngine,
            appContext = this.appContext,
            contactsManager = contactsManager,
            deviceIntelligence = deviceIntelligence,
            enableNavigationTool = true
        )
    }

    fun release() {
        speechRecognitionManager.destroy()
        textToSpeechManager.shutdown()
        voiceOutputManager.shutdown()
    }
}
