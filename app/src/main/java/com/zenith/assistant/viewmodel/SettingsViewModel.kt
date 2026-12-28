package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.ai.AIGatewayManager
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.voice.ZenithVoiceOutputManager
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.domain.model.BrainLanguage
import com.zenith.assistant.domain.model.ResponseStyle
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import com.zenith.assistant.speech.TextToSpeechManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

data class ProviderFormState(
    val editingProfileId: String? = null,
    val providerType: ProviderType = ProviderType.DEEPSEEK,
    val displayName: String = ProviderType.DEEPSEEK.displayName,
    val baseUrl: String = ProviderType.DEEPSEEK.defaultBaseUrl,
    val endpointPath: String = ProviderType.DEEPSEEK.defaultEndpointPath,
    val modelName: String = ProviderType.DEEPSEEK.defaultModel,
    val newApiKey: String = "",
    val authMethod: AuthMethod = ProviderType.DEEPSEEK.defaultAuthMethod,
    val authHeaderOrParamName: String = ProviderType.DEEPSEEK.defaultAuthHeaderName,
    val customHeadersJson: String = "{}",
    val customConfigJson: String = "{\"temperature\":0.65,\"max_tokens\":1024}"
)

data class GatewaySettingsUiState(
    val settings: AppSettings = AppSettings(),
    val profiles: List<ProviderProfile> = emptyList(),
    val maskedKeys: Map<String, String> = emptyMap(),
    val form: ProviderFormState = ProviderFormState(),
    val testingProfileId: String? = null,
    val fetchingModels: Boolean = false,
    val discoveredModels: List<String> = emptyList(),
    val statusBanner: String? = null
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val providerRepository: ProviderRepository,
    private val gatewayManager: AIGatewayManager,
    private val ttsManager: TextToSpeechManager
,
    private val voiceOutputManager: ZenithVoiceOutputManager? = null
) : ViewModel() {

    private val formState = MutableStateFlow(ProviderFormState())
    private val testingProfileId = MutableStateFlow<String?>(null)
    private val fetchingModels = MutableStateFlow(false)
    private val discoveredModels = MutableStateFlow<List<String>>(emptyList())
    private val statusBanner = MutableStateFlow<String?>(null)
    private val keyRefreshTick = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            val seeded = providerRepository.ensureSeeded()
            settingsRepository.updateSettings { current ->
                if (current.activeProviderId.isBlank() && seeded.isNotEmpty()) {
                    current.copy(activeProviderId = seeded.first().id)
                } else current
            }
        }
    }

    val uiState: StateFlow<GatewaySettingsUiState> = combine(
        settingsRepository.settingsFlow,
        providerRepository.profilesFlow,
        formState,
        testingProfileId,
        fetchingModels,
        discoveredModels,
        statusBanner,
        keyRefreshTick
    ) { values ->
        val settings = values[0] as AppSettings
        @Suppress("UNCHECKED_CAST")
        val profiles = values[1] as List<ProviderProfile>
        val form = values[2] as ProviderFormState
        val testingId = values[3] as String?
        val fetching = values[4] as Boolean
        @Suppress("UNCHECKED_CAST")
        val models = values[5] as List<String>
        val banner = values[6] as String?

        val maskedMap = profiles.associate { it.id to providerRepository.getMaskedKey(it.id) }
        GatewaySettingsUiState(
            settings = settings,
            profiles = profiles,
            maskedKeys = maskedMap,
            form = form,
            testingProfileId = testingId,
            fetchingModels = fetching,
            discoveredModels = models,
            statusBanner = banner
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GatewaySettingsUiState()
    )

    fun setConnectionMode(mode: ConnectionMode) {
        updateSettings { it.copy(connectionMode = mode) }
        if (mode == ConnectionMode.CLOUDFLARE_GATEWAY && formState.value.editingProfileId == null) {
            formState.value = formState.value.copy(
                baseUrl = "https://gateway.ai.cloudflare.com/v1/{account_id}/{gateway_id}/compat",
                endpointPath = "/chat/completions"
            )
        } else if (mode == ConnectionMode.DIRECT_API && formState.value.editingProfileId == null) {
            val type = formState.value.providerType
            formState.value = formState.value.copy(
                baseUrl = type.defaultBaseUrl,
                endpointPath = type.defaultEndpointPath
            )
        }
    }

    fun setFallbackEnabled(enabled: Boolean) {
        updateSettings { it.copy(fallbackEnabled = enabled) }
    }

    fun selectProviderType(type: ProviderType) {
        val current = formState.value
        val isCloudflare = uiState.value.settings.connectionMode == ConnectionMode.CLOUDFLARE_GATEWAY
        discoveredModels.value = emptyList()
        formState.value = current.copy(
            providerType = type,
            displayName = if (current.editingProfileId == null) type.displayName else current.displayName,
            baseUrl = if (isCloudflare && type != ProviderType.MOCK) {
                "https://gateway.ai.cloudflare.com/v1/{account_id}/{gateway_id}/compat"
            } else type.defaultBaseUrl,
            endpointPath = if (isCloudflare && type != ProviderType.MOCK) "/chat/completions" else type.defaultEndpointPath,
            modelName = type.defaultModel,
            authMethod = type.defaultAuthMethod,
            authHeaderOrParamName = type.defaultAuthHeaderName
        )
    }

    fun updateForm(transform: (ProviderFormState) -> ProviderFormState) {
        formState.value = transform(formState.value)
    }

    fun selectAuthMethod(method: AuthMethod) {
        formState.value = formState.value.copy(
            authMethod = method,
            authHeaderOrParamName = method.defaultParamName
        )
    }

    fun startEditing(profile: ProviderProfile) {
        discoveredModels.value = emptyList()
        updateSettings { it.copy(connectionMode = profile.connectionMode) }
        formState.value = ProviderFormState(
            editingProfileId = profile.id,
            providerType = profile.providerType,
            displayName = profile.displayName,
            baseUrl = profile.baseUrl,
            endpointPath = profile.endpointPath,
            modelName = profile.modelName,
            newApiKey = "", // Blank preserves existing encrypted key
            authMethod = profile.authMethod,
            authHeaderOrParamName = profile.authHeaderOrParamName,
            customHeadersJson = profile.customHeadersJson,
            customConfigJson = profile.customConfigJson
        )
        statusBanner.value = "Editing '${profile.displayName}'. Leave API key blank to keep saved key."
    }

    fun cancelEditing() {
        discoveredModels.value = emptyList()
        formState.value = ProviderFormState()
    }

    fun saveProviderProfile() {
        val form = formState.value
        val mode = uiState.value.settings.connectionMode
        viewModelScope.launch {
            val existing = form.editingProfileId?.let { providerRepository.getProfileById(it) }
            val profile = ProviderProfile(
                id = existing?.id ?: UUID.randomUUID().toString(),
                displayName = form.displayName.trim().ifEmpty { form.providerType.displayName },
                providerType = form.providerType,
                connectionMode = mode,
                baseUrl = form.baseUrl.trim(),
                endpointPath = form.endpointPath.trim(),
                modelName = form.modelName.trim(),
                authMethod = form.authMethod,
                authHeaderOrParamName = form.authHeaderOrParamName.trim(),
                customHeadersJson = form.customHeadersJson.trim().ifEmpty { "{}" },
                customConfigJson = form.customConfigJson.trim().ifEmpty { "{}" },
                enabled = existing?.enabled ?: true,
                isDefault = existing?.isDefault ?: false,
                fallbackPriority = existing?.fallbackPriority ?: 0
            )
            val saved = providerRepository.saveProfile(profile, form.newApiKey)
            keyRefreshTick.value++
            formState.value = ProviderFormState()
            discoveredModels.value = emptyList()
            statusBanner.value = "Saved '${saved.displayName}'. Tap TEST to verify connection."
        }
    }

    fun useNow(profileId: String) {
        viewModelScope.launch {
            providerRepository.setEnabled(profileId, true)
            updateSettings { it.copy(activeProviderId = profileId) }
            val name = providerRepository.getProfileById(profileId)?.displayName ?: "Provider"
            statusBanner.value = "Active AI provider switched to '$name'."
        }
    }

    fun testProfile(profileId: String) {
        if (testingProfileId.value != null) return
        testingProfileId.value = profileId
        viewModelScope.launch {
            val result = gatewayManager.testProfile(profileId)
            testingProfileId.value = null
            statusBanner.value = "${result.status.label}: ${result.message}"
        }
    }

    fun fetchModelsForForm() {
        if (fetchingModels.value) return
        val form = formState.value
        fetchingModels.value = true
        viewModelScope.launch {
            val tempProfile = ProviderProfile(
                id = form.editingProfileId ?: "temp",
                displayName = form.displayName,
                providerType = form.providerType,
                connectionMode = uiState.value.settings.connectionMode,
                baseUrl = form.baseUrl,
                endpointPath = form.endpointPath,
                modelName = form.modelName,
                authMethod = form.authMethod,
                authHeaderOrParamName = form.authHeaderOrParamName,
                customHeadersJson = form.customHeadersJson,
                customConfigJson = form.customConfigJson
            )
            val res = gatewayManager.fetchModelsForProfile(tempProfile, form.newApiKey)
            fetchingModels.value = false
            res.fold(
                onSuccess = { models ->
                    discoveredModels.value = models
                    statusBanner.value = "Found ${models.size} models. Tap one to select or keep custom name."
                },
                onFailure = { err ->
                    statusBanner.value = "Model list unavailable (${err.localizedMessage}). Enter model name manually."
                }
            )
        }
    }

    fun toggleEnabled(profile: ProviderProfile) {
        viewModelScope.launch {
            providerRepository.setEnabled(profile.id, !profile.enabled)
        }
    }

    fun setDefault(profileId: String) {
        viewModelScope.launch {
            providerRepository.setDefaultProfile(profileId)
            statusBanner.value = "Default provider updated."
        }
    }

    fun toggleFallback(profileId: String) {
        viewModelScope.launch {
            providerRepository.toggleFallback(profileId)
        }
    }

    fun deleteApiKey(profileId: String) {
        viewModelScope.launch {
            providerRepository.deleteApiKey(profileId)
            keyRefreshTick.value++
            statusBanner.value = "Encrypted API key removed."
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            providerRepository.deleteProfile(profileId)
            keyRefreshTick.value++
            val remaining = providerRepository.ensureSeeded()
            if (uiState.value.settings.activeProviderId == profileId && remaining.isNotEmpty()) {
                updateSettings { it.copy(activeProviderId = remaining.first().id) }
            }
            if (formState.value.editingProfileId == profileId) {
                formState.value = ProviderFormState()
            }
            statusBanner.value = "Provider profile deleted."
        }
    }

    fun dismissBanner() {
        statusBanner.value = null
    }


    fun setCustomSystemPrompt(prompt: String) = updateSettings { it.copy(customSystemPrompt = prompt) }
    fun resetSystemPrompt() = updateSettings { it.copy(customSystemPrompt = "") }
    fun setPreferredLanguage(language: BrainLanguage) = updateSettings { it.copy(preferredLanguage = language) }
    fun setResponseStyle(style: ResponseStyle) = updateSettings { it.copy(responseStyle = style) }
    fun setMemoryEnabled(enabled: Boolean) = updateSettings { it.copy(memoryEnabled = enabled) }
    fun setContextMessageLimit(limit: Int) = updateSettings { it.copy(contextMessageLimit = limit.coerceIn(4, 30)) }

    fun setVoiceLanguage(language: VoiceLanguage) = updateSettings { it.copy(voiceLanguage = language) }
    fun setTtsSpeechRate(rate: Float) = updateSettings { it.copy(ttsSpeechRate = rate) }
    fun setThemeStyle(style: ZenithThemeStyle) = updateSettings { it.copy(themeStyle = style) }
    fun setFloatingBubbleEnabled(enabled: Boolean) = updateSettings { it.copy(floatingBubbleEnabled = enabled) }
    fun setWakeWordEnabled(enabled: Boolean) = updateSettings { it.copy(wakeWordEnabled = enabled) }
    fun setContinuousVoiceMode(enabled: Boolean) = updateSettings { it.copy(continuousVoiceMode = enabled) }
    fun setAutomationEnabled(enabled: Boolean) = updateSettings { it.copy(automationEnabled = enabled) }

    fun testTtsVoice() {
        val current = uiState.value.settings
        val sample = when (current.voiceLanguage) {
            VoiceLanguage.ENGLISH_US -> "ZENITH voice calibration complete. Ready for your command."
            VoiceLanguage.HINDI_IN -> "नमस्ते, मैं ज़ेनिथ हूँ। आपकी सहायता के लिए तैयार हूँ।"
            VoiceLanguage.URDU_PK -> "السلام علیکم، میں زینتھ ہوں۔ آپ کی مدد کے لیے تیار ہوں۔"
        }
        ttsManager.speak(sample, current.voiceLanguage.localeTag, current.ttsSpeechRate)
    }

    private fun updateSettings(block: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.updateSettings(block) }
    }

    fun saveElevenLabsSettings(enabled: Boolean, apiKey: String, voiceId: String, modelId: String) {
        viewModelScope.launch {
            settingsRepository.updateSettings {
                it.copy(
                    elevenLabsEnabled = enabled,
                    elevenLabsApiKey = apiKey.trim(),
                    elevenLabsVoiceId = voiceId.trim(),
                    elevenLabsModelId = modelId.trim().ifEmpty { "eleven_multilingual_v2" }
                )
            }
        }
    }

    fun testElevenLabsStrict(
        apiKey: String,
        voiceId: String,
        modelId: String,
        onResult: (Boolean, String) -> Unit
    ) {
        val mgr = voiceOutputManager
        if (mgr == null) {
            onResult(false, "Voice output manager not initialized.")
            return
        }
        saveElevenLabsSettings(true, apiKey, voiceId, modelId)
        mgr.testElevenLabsStrict(
            apiKey = apiKey.trim(),
            voiceId = voiceId.trim(),
            modelId = modelId.trim().ifEmpty { "eleven_multilingual_v2" },
            onResult = onResult
        )
    }
}