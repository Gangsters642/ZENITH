package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.routines.RoutineRepository
import com.zenith.assistant.routines.ZenithRoutine
import com.zenith.assistant.voice.WakeWordController
import com.zenith.assistant.voice.ZenithVoiceOutputManager
import com.zenith.assistant.overlay.ZenithFloatingBubbleService
import com.zenith.assistant.voice.ZenithWakeWordService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RoutinesHubUiState(
    val routines: List<ZenithRoutine> = emptyList(),
    val wakeWordEnabled: Boolean = false,
    val wakeWordRunning: Boolean = false,
    val floatingBubbleRunning: Boolean = false,
    val continuousVoiceMode: Boolean = true,
    val elevenLabsEnabled: Boolean = false,
    val elevenLabsApiKey: String = "",
    val elevenLabsVoiceId: String = "",
    val elevenLabsModelId: String = "eleven_multilingual_v2",
    val statusBanner: String? = null
)

class RoutinesViewModel(
    private val routineRepository: RoutineRepository,
    private val wakeWordController: WakeWordController,
    private val settingsRepository: SettingsRepository,
    private val voiceOutputManager: ZenithVoiceOutputManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(RoutinesHubUiState())
    val uiState: StateFlow<RoutinesHubUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                routineRepository.observeRoutines(),
                settingsRepository.settingsFlow,
                ZenithWakeWordService.isRunning
            ) { list, settings, running ->
                Triple(list, settings, running)
            }.collect { (list, settings, running) ->
                _uiState.update {
                    it.copy(
                        routines = list,
                        wakeWordEnabled = settings.wakeWordEnabled,
                        wakeWordRunning = running,
                        floatingBubbleRunning = ZenithFloatingBubbleService.isRunning.value,
                        continuousVoiceMode = settings.continuousVoiceMode,
                        elevenLabsEnabled = settings.elevenLabsEnabled,
                        elevenLabsApiKey = settings.elevenLabsApiKey,
                        elevenLabsVoiceId = settings.elevenLabsVoiceId,
                        elevenLabsModelId = settings.elevenLabsModelId
                    )
                }
            }
        }
    }


    fun setFloatingBubblePref(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateSettings { it.copy(floatingBubbleEnabled = enabled) }
            _uiState.update {
                it.copy(
                    floatingBubbleRunning = ZenithFloatingBubbleService.isRunning.value,
                    statusBanner = if (enabled) "Floating Galaxy Bubble ACTIVE." else "Floating Galaxy Bubble closed."
                )
            }
        }
    }

    fun toggleWakeWord(enabled: Boolean) {
        viewModelScope.launch {
            val res = wakeWordController.setWakeWordEnabled(enabled)
            _uiState.update { it.copy(statusBanner = res.message) }
        }
    }

    fun toggleContinuousVoice(enabled: Boolean) {
        viewModelScope.launch {
            val res = wakeWordController.setContinuousVoiceMode(enabled)
            _uiState.update { it.copy(statusBanner = res.message) }
        }
    }

    fun saveElevenLabsConfig(enabled: Boolean, apiKey: String, voiceId: String, modelId: String) {
        viewModelScope.launch {
            settingsRepository.updateSettings {
                it.copy(
                    elevenLabsEnabled = enabled,
                    elevenLabsApiKey = apiKey.trim(),
                    elevenLabsVoiceId = voiceId.trim(),
                    elevenLabsModelId = modelId.trim().ifEmpty { "eleven_multilingual_v2" }
                )
            }
            _uiState.update {
                it.copy(statusBanner = if (enabled) "ElevenLabs Voice saved & ENABLED." else "ElevenLabs Voice settings saved.")
            }
        }
    }

    fun testElevenLabsVoice(apiKey: String, voiceId: String, modelId: String) {
        viewModelScope.launch {
            settingsRepository.updateSettings {
                it.copy(
                    elevenLabsEnabled = true,
                    elevenLabsApiKey = apiKey.trim(),
                    elevenLabsVoiceId = voiceId.trim(),
                    elevenLabsModelId = modelId.trim().ifEmpty { "eleven_multilingual_v2" }
                )
            }
            val current = settingsRepository.settingsFlow.first()
            _uiState.update { it.copy(statusBanner = "Testing ElevenLabs voice...") }
            voiceOutputManager.speak(
                rawText = "Yes sir, hukum karein. ZENITH ElevenLabs voice ready hai.",
                settings = current,
                onError = { err ->
                    _uiState.update { it.copy(statusBanner = "ElevenLabs failed ($err) — fallback TTS played.") }
                },
                onDone = {
                    _uiState.update { it.copy(statusBanner = "Voice test complete.") }
                }
            )
        }
    }

    fun createRoutine(name: String, prompt: String, hour: Int, minute: Int) {
        if (name.isBlank() || prompt.isBlank()) {
            _uiState.update { it.copy(statusBanner = "Routine name and Brain instruction are required.") }
            return
        }
        viewModelScope.launch {
            val r = routineRepository.createRoutine(name, prompt, hour, minute)
            _uiState.update { it.copy(statusBanner = "Scheduled '${r.name}' daily at ${r.formattedTime()}.") }
        }
    }

    fun toggleRoutine(id: String, enabled: Boolean) {
        viewModelScope.launch {
            val r = routineRepository.setRoutineEnabled(id, enabled)
            if (r != null) {
                _uiState.update { it.copy(statusBanner = "'${r.name}' is now ${if (enabled) "ENABLED" else "PAUSED"}.") }
            }
        }
    }

    fun runRoutineNow(id: String) {
        viewModelScope.launch {
            val r = routineRepository.runRoutineNow(id)
            if (r != null) {
                _uiState.update { it.copy(statusBanner = "Running '${r.name}' in background now...") }
            }
        }
    }

    fun deleteRoutine(id: String) {
        viewModelScope.launch {
            routineRepository.deleteRoutine(id)
            _uiState.update { it.copy(statusBanner = "Deleted routine.") }
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }
}
