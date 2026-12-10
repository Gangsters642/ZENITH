package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.zenith.assistant.di.ZenithContainer

class ZenithViewModelFactory(
    private val container: ZenithContainer
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(HomeViewModel::class.java) ->
                HomeViewModel(
                    container.settingsRepository,
                    container.providerRepository,
                    container.memoryManager,
                    container.textToSpeechManager
                ) as T
            modelClass.isAssignableFrom(ChatViewModel::class.java) ->
                ChatViewModel(
                    container.chatRepository,
                    container.providerRepository,
                    container.memoryManager,
                    container.settingsRepository,
                    container.speechRecognitionManager,
                    container.textToSpeechManager
                ) as T
            modelClass.isAssignableFrom(VoiceViewModel::class.java) ->
                VoiceViewModel(
                    container.chatRepository,
                    container.settingsRepository,
                    container.speechRecognitionManager,
                    container.textToSpeechManager
                ) as T
            modelClass.isAssignableFrom(MemoryViewModel::class.java) ->
                MemoryViewModel(container.memoryManager) as T
            modelClass.isAssignableFrom(SettingsViewModel::class.java) ->
                SettingsViewModel(
                    container.settingsRepository,
                    container.providerRepository,
                    container.aiGatewayManager,
                    container.textToSpeechManager
                , container.voiceOutputManager) as T
            modelClass.isAssignableFrom(UpdateViewModel::class.java) ->
                UpdateViewModel(
                    container.appContext,
                    container.gitHubReleaseService,
                    container.apkDownloader,
                    container.apkVerifier,
                    container.apkInstaller
                ) as T
            modelClass.isAssignableFrom(AutomationViewModel::class.java) ->
                AutomationViewModel(container.automationManager, container.deviceControlManager, container.settingsRepository) as T
            modelClass.isAssignableFrom(RoutinesViewModel::class.java) ->
                RoutinesViewModel(container.routineRepository, container.wakeWordController, container.settingsRepository, container.voiceOutputManager) as T
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
