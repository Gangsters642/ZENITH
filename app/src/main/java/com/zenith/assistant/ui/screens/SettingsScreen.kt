package com.zenith.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import com.zenith.assistant.voice.ZenithWakeWordService
import com.zenith.assistant.overlay.ZenithFloatingBubbleService
import com.zenith.assistant.automation.ZenithAccessibilityService
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.core.content.ContextCompat
import android.provider.Settings
import android.net.Uri
import android.content.pm.PackageManager
import android.content.Intent
import android.Manifest
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.BuildConfig
import com.zenith.assistant.ai.UrlBuilder
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ConnectionStatus
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
import com.zenith.assistant.domain.model.BrainLanguage
import com.zenith.assistant.domain.model.ResponseStyle
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import com.zenith.assistant.ui.components.GlassCard
import com.zenith.assistant.viewmodel.SettingsViewModel
import java.util.Locale

private val StatusGreen = Color(0xFF1EE6A8)
private val StatusAmber = Color(0xFFFFB74D)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
    onOpenUpdates: () -> Unit = {},
    onOpenAutomation: () -> Unit = {},
    onOpenRoutines: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val form = state.form
    val primary = MaterialTheme.colorScheme.primary

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("AI API & Gateway Settings", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Status Banner
            if (state.statusBanner != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = primary.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, primary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = state.statusBanner.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = primary,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = viewModel::dismissBanner) { Text("OK") }
                    }
                }
            }

            // 1. AI CONNECTION ARCHITECTURE CARD (Exact Screenshot Layout)
// SETTINGS_BADGES_HUB_V2
var selectedSettingsBadge by remember { mutableStateOf<String?>(null) }
val vipContext = LocalContext.current
val vipBubbleRunning by ZenithFloatingBubbleService.isRunning.collectAsStateWithLifecycle()
val vipWakeRunning by ZenithWakeWordService.isRunning.collectAsStateWithLifecycle()

if (selectedSettingsBadge == null) {
    VipSettingsControlCenterHub(
        providerCount = state.profiles.size,
        automationActive = state.settings.automationEnabled && ZenithAccessibilityService.isConnected(),
        bubbleActive = vipBubbleRunning,
        wakeActive = vipWakeRunning,
        elevenLabsActive = state.settings.elevenLabsEnabled,
        onSelectSection = { selectedSettingsBadge = it }
    )
} else {
    VipSectionTopHeader(
        sectionId = selectedSettingsBadge ?: "API",
        onBack = { selectedSettingsBadge = null }
    )
    if (selectedSettingsBadge == "AUTOMATION") {
        VipAutomationAndWakeHub(
            context = vipContext,
            bubbleRunning = vipBubbleRunning,
            wakeRunning = vipWakeRunning
        )
    }
}

if (selectedSettingsBadge == "API") {
GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "AI CONNECTION ARCHITECTURE • ${state.settings.connectionMode.badgeLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = primary
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ArchitectureModeButton(
                        label = ConnectionMode.CLOUDFLARE_GATEWAY.displayName,
                        selected = state.settings.connectionMode == ConnectionMode.CLOUDFLARE_GATEWAY,
                        onClick = { viewModel.setConnectionMode(ConnectionMode.CLOUDFLARE_GATEWAY) },
                        modifier = Modifier.weight(1f)
                    )
                    ArchitectureModeButton(
                        label = ConnectionMode.DIRECT_API.displayName,
                        selected = state.settings.connectionMode == ConnectionMode.DIRECT_API,
                        onClick = { viewModel.setConnectionMode(ConnectionMode.DIRECT_API) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Explicit Fallback Routing", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "If primary fails (timeout/5xx/rate limit), try enabled Fallback profiles and notify you.",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Switch(
                        checked = state.settings.fallbackEnabled,
                        onCheckedChange = viewModel::setFallbackEnabled
                    )
                }
            }
}

            // 2. ADD / EDIT AI PROVIDER FORM CARD
            if (selectedSettingsBadge == "API") {
GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (form.editingProfileId != null) "EDIT AI PROVIDER" else "ADD AI PROVIDER",
                        style = MaterialTheme.typography.labelMedium,
                        color = primary
                    )
                    if (form.editingProfileId != null) {
                        TextButton(onClick = viewModel::cancelEditing) { Text("Cancel Edit") }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))

                // Horizontal scrollable row of all 13 providers
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProviderType.entries.forEach { type ->
                        val selected = form.providerType == type
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, if (selected) primary else primary.copy(alpha = 0.15f)),
                            modifier = Modifier.clickable { viewModel.selectProviderType(type) }
                        ) {
                            Text(
                                text = type.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                GatewayInputField(
                    label = "PROVIDER NAME",
                    value = form.displayName,
                    onValueChange = { v -> viewModel.updateForm { it.copy(displayName = v) } }
                )

                GatewayInputField(
                    label = "API BASE URL (HTTPS)",
                    value = form.baseUrl,
                    onValueChange = { v -> viewModel.updateForm { it.copy(baseUrl = v) } }
                )

                if (UrlBuilder.isInsecureHttp(form.baseUrl)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = StatusAmber, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Warning: HTTP is unencrypted. Use HTTPS whenever possible.",
                            style = MaterialTheme.typography.labelMedium,
                            color = StatusAmber
                        )
                    }
                }

                GatewayInputField(
                    label = "API ENDPOINT PATH",
                    value = form.endpointPath,
                    onValueChange = { v -> viewModel.updateForm { it.copy(endpointPath = v) } }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        GatewayInputField(
                            label = "MODEL NAME (CUSTOMIZABLE)",
                            value = form.modelName,
                            onValueChange = { v -> viewModel.updateForm { it.copy(modelName = v) } }
                        )
                    }
                    OutlinedButton(
                        onClick = viewModel::fetchModelsForForm,
                        enabled = !state.fetchingModels && form.providerType != ProviderType.MOCK,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp),
                        modifier = Modifier.padding(bottom = 10.dp)
                    ) {
                        if (state.fetchingModels) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.CloudDownload, contentDescription = "Fetch Models", modifier = Modifier.size(18.dp))
                        }
                    }
                }

                if (state.discoveredModels.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.discoveredModels.take(20).forEach { modelId ->
                            FilterChip(
                                selected = form.modelName == modelId,
                                onClick = { viewModel.updateForm { it.copy(modelName = modelId) } },
                                label = { Text(modelId, maxLines = 1) }
                            )
                        }
                    }
                }

                GatewayInputField(
                    label = "NEW API KEY (LEAVE BLANK TO KEEP SAVED KEY)",
                    value = form.newApiKey,
                    onValueChange = { v -> viewModel.updateForm { it.copy(newApiKey = v) } },
                    isSecret = true
                )

                // Auth Method Chips (Matches Screenshot)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AuthMethod.entries.forEach { method ->
                        val selected = form.authMethod == method
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.secondary else Color.Transparent
                            ),
                            modifier = Modifier.clickable { viewModel.selectAuthMethod(method) }
                        ) {
                            Text(
                                text = method.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                if (form.authMethod != AuthMethod.NO_AUTH) {
                    GatewayInputField(
                        label = "AUTH HEADER / QUERY PARAM NAME",
                        value = form.authHeaderOrParamName,
                        onValueChange = { v -> viewModel.updateForm { it.copy(authHeaderOrParamName = v) } }
                    )
                }

                GatewayInputField(
                    label = "CUSTOM HEADERS (JSON)",
                    value = form.customHeadersJson,
                    onValueChange = { v -> viewModel.updateForm { it.copy(customHeadersJson = v) } }
                )

                GatewayInputField(
                    label = "CUSTOM CONFIG (JSON)",
                    value = form.customConfigJson,
                    onValueChange = { v -> viewModel.updateForm { it.copy(customConfigJson = v) } }
                )

                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = viewModel::saveProviderProfile,
                    border = BorderStroke(1.2.dp, primary),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text(
                        text = if (form.editingProfileId != null) "UPDATE PROVIDER" else "SAVE PROVIDER",
                        color = primary,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Security: API keys are encrypted with Android Keystore AES-256-GCM outside SQLite. For production apps, route traffic through your own backend proxy instead of storing keys on-device.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
}

            // 3. SAVED PROVIDER PROFILE CARDS (Matches Screenshot)
            state.profiles.forEach { profile ->
                val isActive = profile.id == state.settings.activeProviderId
                val resolvedUrl = UrlBuilder.buildEndpointUrl(
                    profile.baseUrl,
                    profile.endpointPath,
                    profile.modelName
                ).getOrDefault(profile.baseUrl)
                val maskedKey = state.maskedKeys[profile.id] ?: "None"
                val isTesting = state.testingProfileId == profile.id

                SavedProviderCard(
                    profile = profile,
                    isActive = isActive,
                    resolvedEndpoint = resolvedUrl,
                    maskedKey = maskedKey,
                    isTesting = isTesting,
                    onUseNow = { viewModel.useNow(profile.id) },
                    onTest = { viewModel.testProfile(profile.id) },
                    onEdit = { viewModel.startEditing(profile) },
                    onToggleDisable = { viewModel.toggleEnabled(profile) },
                    onSetDefault = { viewModel.setDefault(profile.id) },
                    onToggleFallback = { viewModel.toggleFallback(profile.id) },
                    onDeleteKey = { viewModel.deleteApiKey(profile.id) },
                    onDeleteProfile = { viewModel.deleteProfile(profile.id) }
                )
            }


            // 3.5 BRAIN IDENTITY, CONTEXT & MEMORY SETTINGS (Phase 3)
            if (selectedSettingsBadge == "BRAIN") {
GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "BRAIN & MEMORY SETTINGS",
                    style = MaterialTheme.typography.labelMedium,
                    color = primary
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Intelligent Personal Memory", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "Retrieve relevant local memories and save/forget naturally during chat (0 extra API calls).",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Switch(
                        checked = state.settings.memoryEnabled,
                        onCheckedChange = viewModel::setMemoryEnabled
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text("Preferred Brain Language", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BrainLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = state.settings.preferredLanguage == lang,
                            onClick = { viewModel.setPreferredLanguage(lang) },
                            label = { Text(lang.displayName) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text("Response Style", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ResponseStyle.entries.forEach { style ->
                        FilterChip(
                            selected = state.settings.responseStyle == style,
                            onClick = { viewModel.setResponseStyle(style) },
                            label = { Text(style.displayName) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Conversation Context Limit", style = MaterialTheme.typography.bodyLarge)
                    Text("${state.settings.contextMessageLimit} msgs", color = primary)
                }
                Slider(
                    value = state.settings.contextMessageLimit.toFloat(),
                    onValueChange = { viewModel.setContextMessageLimit(it.toInt()) },
                    valueRange = 4f..30f
                )

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ZENITH System Prompt (Optional Override)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (state.settings.customSystemPrompt.isNotBlank()) {
                        TextButton(onClick = viewModel::resetSystemPrompt) { Text("Reset Default") }
                    }
                }
                OutlinedTextField(
                    value = state.settings.customSystemPrompt,
                    onValueChange = viewModel::setCustomSystemPrompt,
                    placeholder = { Text("Leave blank to use built-in ZENITH personal companion identity") },
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
}

            
            // VOICE INTEGRATION (ELEVENLABS) — Right beside API Gateway
            if (selectedSettingsBadge == "VOICE") {
GlassCard(modifier = Modifier.fillMaxWidth()) {
                var elEnabled by remember(state.settings.elevenLabsEnabled) { mutableStateOf(state.settings.elevenLabsEnabled) }
                var elKey by remember(state.settings.elevenLabsApiKey) { mutableStateOf(state.settings.elevenLabsApiKey) }
                var elVoiceId by remember(state.settings.elevenLabsVoiceId) { mutableStateOf(state.settings.elevenLabsVoiceId) }
                var elModel by remember(state.settings.elevenLabsModelId) { mutableStateOf(state.settings.elevenLabsModelId) }
                var elStatus by remember { mutableStateOf<String?>(null) }
                var elTesting by remember { mutableStateOf(false) }

                Text("VOICE INTEGRATION (ELEVENLABS)", style = MaterialTheme.typography.labelMedium, color = primary)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Enable ElevenLabs Voice", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (elEnabled && elKey.isNotBlank() && elVoiceId.isNotBlank())
                                "ACTIVE • Voice Screen + Wake-Word dono par ElevenLabs chalega."
                            else
                                "API Key aur Voice ID daal kar Test karein — Android TTS fallback band rahega test par.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Switch(
                        checked = elEnabled,
                        onCheckedChange = { checked ->
                            elEnabled = checked
                            viewModel.saveElevenLabsSettings(checked, elKey, elVoiceId, elModel)
                            elStatus = if (checked) "ElevenLabs ENABLED." else "ElevenLabs OFF (Android TTS active)."
                        }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = elKey,
                    onValueChange = { elKey = it },
                    label = { Text("ElevenLabs API Key (sk_...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = elVoiceId,
                    onValueChange = { elVoiceId = it },
                    label = { Text("Voice ID (e.g. JBFqnCBsd6RMkjVDRZzb)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = elModel,
                    onValueChange = { elModel = it },
                    label = { Text("Model ID (eleven_multilingual_v2)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (elStatus != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = elStatus.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = primary
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            elEnabled = true
                            viewModel.saveElevenLabsSettings(true, elKey, elVoiceId, elModel)
                            elStatus = "Saved & Enabled! Ab Test Voice dabayein."
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Save & Enable") }
                    OutlinedButton(
                        enabled = !elTesting,
                        onClick = {
                            elTesting = true
                            elStatus = "ElevenLabs se audio mangwa raha hoon..."
                            viewModel.testElevenLabsStrict(elKey, elVoiceId, elModel) { ok, msg ->
                                elTesting = false
                                elEnabled = ok || elEnabled
                                elStatus = if (ok) "SUCCESS: $msg" else "FAILED: $msg"
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (elTesting) "Testing..." else "Test Voice") }
                }
            }
}

            // 4. VOICE & TTS SECTION (Preserved)
            if (selectedSettingsBadge == "VOICE") {
GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "VOICE & SPEECH",
                    style = MaterialTheme.typography.labelMedium,
                    color = primary
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VoiceLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = state.settings.voiceLanguage == lang,
                            onClick = { viewModel.setVoiceLanguage(lang) },
                            label = { Text(lang.label) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("TTS Speech Rate", style = MaterialTheme.typography.bodyLarge)
                    Text(String.format(Locale.US, "%.2fx", state.settings.ttsSpeechRate), color = primary)
                }
                Slider(
                    value = state.settings.ttsSpeechRate,
                    onValueChange = viewModel::setTtsSpeechRate,
                    valueRange = 0.5f..2.0f
                )
                Button(onClick = viewModel::testTtsVoice) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Test Voice Output")
                }
            }
}

            // 5. VISUAL THEME SECTION (Preserved)
            if (selectedSettingsBadge == "APPEARANCE") {
GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("VISUAL THEME", style = MaterialTheme.typography.labelMedium, color = primary)
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ZenithThemeStyle.entries.forEach { style ->
                        FilterChip(
                            selected = state.settings.themeStyle == style,
                            onClick = { viewModel.setThemeStyle(style) },
                            label = { Text(style.displayName) }
                        )
                    }
                }
            }
}



            if (selectedSettingsBadge == "AUTOMATION") {
GlassCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = onOpenAutomation
            ) {
                Text("ANDROID AUTOMATION", style = MaterialTheme.typography.labelMedium, color = primary)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Automation Hub & OS Permissions", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (state.settings.automationEnabled) "Master Switch ON • Tap to manage Accessibility & Notifications"
                            else "Master Switch OFF • Tap to enable Android Automation",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Text("OPEN", style = MaterialTheme.typography.labelMedium, color = primary, fontWeight = FontWeight.Bold)
                }
            }
}


            if (selectedSettingsBadge == "AUTOMATION") {
GlassCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = onOpenRoutines
            ) {
                Text("PHASE 5 • HANDS-FREE & ROUTINES", style = MaterialTheme.typography.labelMedium, color = primary)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Wake-Word & Scheduled Routines", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Configure 'Hey Zenith' background listener, continuous voice, and daily Brain routines.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Text("OPEN", style = MaterialTheme.typography.labelMedium, color = primary, fontWeight = FontWeight.Bold)
                }
            }
}

            // 6. SYSTEM -> UPDATES (ZENITH Update Center)
            if (selectedSettingsBadge == "APPEARANCE") {
GlassCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = onOpenUpdates
            ) {
                Text("SYSTEM", style = MaterialTheme.typography.labelMedium, color = primary)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Updates • ZENITH Update Center", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Installed v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) • Tap to check GitHub Releases",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Text("OPEN", style = MaterialTheme.typography.labelMedium, color = primary, fontWeight = FontWeight.Bold)
                }
            }
}

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ArchitectureModeButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        modifier = modifier.height(42.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.2.dp, if (selected) primary else Color.Transparent)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun GatewayInputField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    isSecret: Boolean = false
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(4.dp))
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        visualTransformation = if (isSecret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
    )
}

@Composable
private fun SavedProviderCard(
    profile: ProviderProfile,
    isActive: Boolean,
    resolvedEndpoint: String,
    maskedKey: String,
    isTesting: Boolean,
    onUseNow: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onToggleDisable: () -> Unit,
    onSetDefault: () -> Unit,
    onToggleFallback: () -> Unit,
    onDeleteKey: () -> Unit,
    onDeleteProfile: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val statusColor = when {
        !profile.enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        profile.connectionStatus == ConnectionStatus.CONNECTED -> StatusGreen
        profile.connectionStatus == ConnectionStatus.UNTESTED -> StatusAmber
        else -> MaterialTheme.colorScheme.error
    }

    val titleSuffix = buildString {
        if (isActive) append(" [ACTIVE]")
        if (profile.isDefault) append(" • DEFAULT")
        if (profile.fallbackPriority > 0) append(" • FB#${profile.fallbackPriority}")
        if (!profile.enabled) append(" [DISABLED]")
    }

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = if (isActive) primary.copy(alpha = 0.7f) else primary.copy(alpha = 0.22f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${profile.displayName}$titleSuffix",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (isTesting) "TESTING..." else profile.connectionStatus.label,
                style = MaterialTheme.typography.labelMedium,
                color = statusColor,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "${profile.providerType.displayName} • ${profile.connectionMode.badgeLabel} • Model: ${profile.modelName.ifBlank { "None" }}",
            style = MaterialTheme.typography.labelMedium,
            color = primary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Endpoint: $resolvedEndpoint | Key: $maskedKey",
            style = MaterialTheme.typography.bodyMedium
        )
        if (!profile.lastStatusDetail.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = profile.lastStatusDetail,
                style = MaterialTheme.typography.labelMedium,
                color = statusColor
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Row 1 Action Pills: USE NOW | TEST | EDIT | DISABLE
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ActionPill("USE NOW", primary, onUseNow)
            ActionPill(if (isTesting) "..." else "TEST", MaterialTheme.colorScheme.secondary, onTest)
            ActionPill("EDIT", MaterialTheme.colorScheme.onSurface, onEdit)
            ActionPill(if (profile.enabled) "DISABLE" else "ENABLE", StatusAmber, onToggleDisable)
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Row 2 Action Pills: SET DEFAULT | FALLBACK | DEL KEY | DELETE
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ActionPill("SET DEFAULT", MaterialTheme.colorScheme.onSurfaceVariant, onSetDefault)
            ActionPill(
                if (profile.fallbackPriority > 0) "FB #${profile.fallbackPriority}" else "FALLBACK",
                if (profile.fallbackPriority > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                onToggleFallback
            )
            ActionPill("DEL KEY", StatusAmber, onDeleteKey)
            ActionPill("DELETE", MaterialTheme.colorScheme.error, onDeleteProfile)
        }
    }
}

@Composable
private fun ActionPill(
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}
// === VIP_SETTINGS_HUB_COMPONENTS_V2 ===

private val VipCardSurface = Color(0xFF121A33)
private val VipCardElevated = Color(0xFF182342)
private val VipCyan = Color(0xFF00F5FF)
private val VipBlue = Color(0xFF3A86FF)
private val VipPurple = Color(0xFF9D4EDD)
private val VipPink = Color(0xFFFF2E93)
private val VipEmerald = Color(0xFF1EE6A8)
private val VipAmber = Color(0xFFFFB703)

@Composable
private fun VipSettingsControlCenterHub(
    providerCount: Int,
    automationActive: Boolean,
    bubbleActive: Boolean,
    wakeActive: Boolean,
    elevenLabsActive: Boolean,
    onSelectSection: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = VipCardSurface,
            border = BorderStroke(
                width = 1.2.dp,
                brush = Brush.horizontalGradient(listOf(VipCyan.copy(alpha = 0.75f), VipPurple.copy(alpha = 0.75f)))
            )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "ZENITH CONTROL CENTER",
                    style = MaterialTheme.typography.labelSmall,
                    color = VipCyan,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Clean, separated settings for APIs, Automation & Pablo Voice",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFDCE8FF)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VipMiniPill(text = "$providerCount APIs", accent = VipBlue)
                    VipMiniPill(
                        text = if (automationActive) "Auto ON" else "Auto Setup",
                        accent = if (automationActive) VipEmerald else VipAmber
                    )
                    VipMiniPill(
                        text = if (wakeActive || bubbleActive) "Pablo Live" else "Standby",
                        accent = if (wakeActive || bubbleActive) VipCyan else Color(0xFF8899BB)
                    )
                }
            }
        }

        VipFeaturedCategoryCard(
            title = "API Gateway & Keys",
            subtitle = "AI providers, API keys, endpoints, model discovery & fallback only",
            badgeText = "$providerCount SAVED",
            accent = VipBlue,
            icon = Icons.Default.Lock,
            onClick = { onSelectSection("API") }
        )

        VipFeaturedCategoryCard(
            title = "Automation & Wake-Word",
            subtitle = "Hey Pablo voice wake-word, Galaxy Bubble, Accessibility & Contacts",
            badgeText = if (automationActive) "ACTIVE" else "CONFIGURE",
            accent = VipCyan,
            icon = Icons.Default.Build,
            onClick = { onSelectSection("AUTOMATION") }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            VipCompactCategoryCard(
                modifier = Modifier.weight(1f),
                title = "Voice & TTS",
                subtitle = "ElevenLabs & speed",
                badgeText = if (elevenLabsActive) "ELEVENLABS" else "SYSTEM",
                accent = VipPink,
                icon = Icons.AutoMirrored.Filled.VolumeUp,
                onClick = { onSelectSection("VOICE") }
            )
            VipCompactCategoryCard(
                modifier = Modifier.weight(1f),
                title = "Brain & Pablo",
                subtitle = "Language & style",
                badgeText = "VIP AI",
                accent = VipPurple,
                icon = Icons.Default.AutoAwesome,
                onClick = { onSelectSection("BRAIN") }
            )
        }

        VipFeaturedCategoryCard(
            title = "Appearance & System",
            subtitle = "Dark themes, visual effects & build information",
            badgeText = "v${BuildConfig.VERSION_NAME}",
            accent = VipEmerald,
            icon = Icons.Default.Star,
            onClick = { onSelectSection("APPEARANCE") }
        )
    }
}

@Composable
private fun VipSectionTopHeader(
    sectionId: String,
    onBack: () -> Unit
) {
    val (title, subtitle, accent) = when (sectionId) {
        "API" -> Triple("API Gateway & Keys", "Pure AI provider setup — zero automation clutter", VipBlue)
        "AUTOMATION" -> Triple("Automation & Wake-Word", "Hands-free control, Galaxy Bubble & system permissions", VipCyan)
        "VOICE" -> Triple("Voice & ElevenLabs", "Speech output, language & natural voice settings", VipPink)
        "BRAIN" -> Triple("Brain & Personality", "Pablo intelligence, language & reply tone", VipPurple)
        else -> Triple("Appearance & System", "Theme visuals & ZENITH app info", VipEmerald)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = VipCardSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    modifier = Modifier.clickable(onClick = onBack),
                    shape = RoundedCornerShape(50),
                    color = accent.copy(alpha = 0.16f),
                    border = BorderStroke(0.8.dp, accent.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "All Settings",
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                VipMiniPill(text = sectionId, accent = accent)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFA7B8D8)
            )
        }
    }
}

@Composable
private fun VipAutomationAndWakeHub(
    context: android.content.Context,
    bubbleRunning: Boolean,
    wakeRunning: Boolean
) {
    val accessibilityReady = ZenithAccessibilityService.isConnected()
    val overlayReady = Settings.canDrawOverlays(context)
    val micReady = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    var contactsPermTick by remember { mutableStateOf(0) }
    val contactsPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { contactsPermTick++ }
    val contactsReady = (contactsPermTick >= 0) &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = VipCardSurface,
            border = BorderStroke(1.dp, VipCyan.copy(alpha = 0.5f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "LIVE HANDS-FREE CONTROLS",
                    style = MaterialTheme.typography.labelSmall,
                    color = VipCyan,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Floating Galaxy Bubble", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (bubbleRunning) "Active over all apps • Tap to speak, drag to X to close" else "Turn ON for 1-tap floating Pablo orb",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (bubbleRunning) VipEmerald else Color(0xFF9EB0D2)
                        )
                    }
                    Switch(
                        checked = bubbleRunning,
                        onCheckedChange = { enable ->
                            if (enable) {
                                if (!Settings.canDrawOverlays(context)) {
                                    context.startActivity(
                                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } else {
                                    ZenithFloatingBubbleService.start(context)
                                }
                            } else {
                                ZenithFloatingBubbleService.stop(context)
                            }
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Wake-Word (\"Hey Pablo\")", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (wakeRunning) "Listening in background • Say Hey Pablo or Hey" else "Enable hands-free background voice assistant",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (wakeRunning) VipEmerald else Color(0xFF9EB0D2)
                        )
                    }
                    Switch(
                        checked = wakeRunning,
                        onCheckedChange = { enable ->
                            if (enable) {
                                if (!micReady) {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } else {
                                    ContextCompat.startForegroundService(context, Intent(context, ZenithWakeWordService::class.java))
                                }
                            } else {
                                ZenithWakeWordService.stop(context)
                            }
                        }
                    )
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = VipCardSurface,
            border = BorderStroke(1.dp, VipBlue.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "AUTOMATION PERMISSIONS HEALTH",
                    style = MaterialTheme.typography.labelSmall,
                    color = VipBlue,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
                val batteryUnrestricted = pm.isIgnoringBatteryOptimizations(context.packageName)
                VipPermissionRow(
                    title = "Keep Accessibility Alive",
                    subtitle = "Set Battery to Unrestricted so Android 15 never stops Accessibility",
                    granted = batteryUnrestricted,
                    onOpen = {
                        context.startActivity(
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                )
                VipPermissionRow(
                    title = "Accessibility Engine",
                    subtitle = "Required for WhatsApp & all-app touch automation",
                    granted = accessibilityReady,
                    onOpen = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                )
                VipPermissionRow(
                    title = "Display Over Apps",
                    subtitle = "Required for Floating Galaxy Bubble & HUD pill",
                    granted = overlayReady,
                    onOpen = {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                )
                VipPermissionRow(
                    title = "Contacts (Read & Save)",
                    subtitle = "Tap to allow direct contact saving & WhatsApp sync",
                    granted = contactsReady,
                    onOpen = {
                        if (!contactsReady) {
                            contactsPermLauncher.launch(
                                arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
                            )
                        } else {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                )
                val notifReady = androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
                VipPermissionRow(
                    title = "Notification Access",
                    subtitle = "Read & reply to incoming WhatsApp & app notifications",
                    granted = notifReady,
                    onOpen = {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                )
            }
        }
    }
}

@Composable
private fun VipPermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    customBadge: String? = null,
    onOpen: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(14.dp),
        color = VipCardElevated,
        border = BorderStroke(0.8.dp, if (granted) VipEmerald.copy(alpha = 0.45f) else VipAmber.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9EB0D2), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            VipMiniPill(
                text = customBadge ?: if (granted) "READY" else "ENABLE",
                accent = if (granted) VipEmerald else VipAmber
            )
        }
    }
}

@Composable
private fun VipFeaturedCategoryCard(
    title: String,
    subtitle: String,
    badgeText: String,
    accent: Color,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = VipCardSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = accent.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    VipMiniPill(text = badgeText, accent = accent)
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFA7B8D8),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun VipCompactCategoryCard(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
    badgeText: String,
    accent: Color,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = VipCardSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = CircleShape,
                    color = accent.copy(alpha = 0.16f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                    }
                }
                VipMiniPill(text = badgeText, accent = accent)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color(0xFFA7B8D8), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun VipMiniPill(text: String, accent: Color) {
    Surface(
        shape = RoundedCornerShape(50),
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(0.7.dp, accent.copy(alpha = 0.5f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1
        )
    }
}
