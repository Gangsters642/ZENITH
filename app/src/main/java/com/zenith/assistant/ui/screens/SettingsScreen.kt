package com.zenith.assistant.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.BuildConfig
import com.zenith.assistant.automation.ZenithAccessibilityService
import com.zenith.assistant.brain.tools.ZenithApiHub
import com.zenith.assistant.domain.model.AuthMethod
import com.zenith.assistant.domain.model.BrainLanguage
import com.zenith.assistant.domain.model.ConnectionMode
import com.zenith.assistant.domain.model.ProviderIdentityResolver
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ProviderType
import com.zenith.assistant.domain.model.ResponseStyle
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import com.zenith.assistant.overlay.ZenithFloatingBubbleService
import com.zenith.assistant.ui.components.neumorphic.NeumorphicButton
import com.zenith.assistant.ui.components.neumorphic.NeumorphicCard
import com.zenith.assistant.ui.components.neumorphic.NeumorphicCategoryTile
import com.zenith.assistant.ui.components.neumorphic.NeumorphicDivider
import com.zenith.assistant.ui.components.neumorphic.NeumorphicInputField
import com.zenith.assistant.ui.components.neumorphic.NeumorphicSectionHeader
import com.zenith.assistant.ui.components.neumorphic.NeumorphicStatusBadge
import com.zenith.assistant.ui.components.neumorphic.NeumorphicSwitchRow
import com.zenith.assistant.ui.components.neumorphic.NeumorphicTopBar
import com.zenith.assistant.ui.components.neumorphic.StatusBadgeTone
import com.zenith.assistant.ui.components.neumorphic.ZenithDesign
import com.zenith.assistant.ui.components.neumorphic.neumorphicRaised
import com.zenith.assistant.ui.theme.NeuAccentBlue
import com.zenith.assistant.ui.theme.NeuAccentViolet
import com.zenith.assistant.ui.theme.NeuBackground
import com.zenith.assistant.ui.theme.NeuBackgroundSecondary
import com.zenith.assistant.ui.theme.NeuError
import com.zenith.assistant.ui.theme.NeuMutedText
import com.zenith.assistant.ui.theme.NeuNavy
import com.zenith.assistant.ui.theme.NeuShadowDark
import com.zenith.assistant.ui.theme.NeuSuccessGreen
import com.zenith.assistant.ui.theme.NeuSurface
import com.zenith.assistant.ui.theme.NeuWarning
import com.zenith.assistant.viewmodel.GatewaySettingsUiState
import com.zenith.assistant.viewmodel.SettingsViewModel
import com.zenith.assistant.voice.ZenithWakeWordService
import kotlin.math.roundToInt

private enum class SettingsCategory(val title: String, val subtitle: String) {
    AI_AND_BRAIN("AI & Brain", "Providers, models, language, style & system prompt"),
    MEMORY("Memory", "Personal memory, recall privacy & Memory Vault"),
    AUTOMATION_DEVICE("Automation & Device", "Android control, permissions, routines & system access"),
    VOICE_ASSISTANT("Voice & Assistant", "ElevenLabs, speech, wake word & Morphic floating orb"),
    APPEARANCE("Appearance", "Light neomorphic accent themes & visual preferences"),
    PRIVACY_SECURITY("Privacy & Security", "Masked API key storage, permissions & local data"),
    ABOUT("About ZENITH", "Version, diagnostics, updates & system info")
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
    onOpenUpdates: () -> Unit = {},
    onOpenAutomation: () -> Unit = {},
    onOpenRoutines: () -> Unit = {},
    onOpenMemoryVault: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var activeCategory by remember { mutableStateOf<SettingsCategory?>(null) }

    BackHandler(enabled = activeCategory != null) {
        activeCategory = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(NeuBackgroundSecondary, NeuBackground, Color(0xFFE3ECFF))
                )
            )
    ) {
        Scaffold(containerColor = Color.Transparent) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = ZenithDesign.ScreenHorizontalPadding)
            ) {
                Spacer(modifier = Modifier.height(10.dp))

                NeumorphicTopBar(
                    title = activeCategory?.title ?: "Settings",
                    subtitle = activeCategory?.subtitle ?: "Central ZENITH Control Hub",
                    onBack = {
                        if (activeCategory != null) activeCategory = null else onNavigateBack()
                    }
                )

                if (!state.statusBanner.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    StatusBannerCard(
                        message = state.statusBanner.orEmpty(),
                        onDismiss = viewModel::dismissBanner
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                AnimatedContent(
                    targetState = activeCategory,
                    transitionSpec = {
                        fadeIn(tween(ZenithDesign.FastAnimMs)) togetherWith
                            fadeOut(tween(ZenithDesign.FastAnimMs))
                    },
                    label = "settingsCategoryNav",
                    modifier = Modifier.weight(1f)
                ) { category ->
                    when (category) {
                        null -> SettingsHubOverview(
                            state = state,
                            onSelectCategory = { activeCategory = it }
                        )
                        SettingsCategory.AI_AND_BRAIN -> AiAndBrainSettingsPage(
                            state = state,
                            viewModel = viewModel
                        )
                        SettingsCategory.MEMORY -> MemorySettingsPage(
                            state = state,
                            viewModel = viewModel,
                            onOpenMemoryVault = onOpenMemoryVault
                        )
                        SettingsCategory.AUTOMATION_DEVICE -> AutomationDeviceSettingsPage(
                            state = state,
                            viewModel = viewModel,
                            onOpenAutomation = onOpenAutomation,
                            onOpenRoutines = onOpenRoutines
                        )
                        SettingsCategory.VOICE_ASSISTANT -> VoiceAssistantSettingsPage(
                            state = state,
                            viewModel = viewModel
                        )
                        SettingsCategory.APPEARANCE -> AppearanceSettingsPage(
                            state = state,
                            viewModel = viewModel
                        )
                        SettingsCategory.PRIVACY_SECURITY -> PrivacySecuritySettingsPage(
                            state = state,
                            onOpenAutomation = onOpenAutomation,
                            onOpenMemoryVault = onOpenMemoryVault
                        )
                        SettingsCategory.ABOUT -> AboutZenithSettingsPage(
                            state = state,
                            onOpenUpdates = onOpenUpdates
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsHubOverview(
    state: GatewaySettingsUiState,
    onSelectCategory: (SettingsCategory) -> Unit
) {
    val bubbleRunning by ZenithFloatingBubbleService.isRunning.collectAsStateWithLifecycle()
    val wakeRunning by ZenithWakeWordService.isRunning.collectAsStateWithLifecycle()

    val activeProfile = state.profiles.firstOrNull { it.id == state.settings.activeProviderId }
        ?: state.profiles.firstOrNull { it.isDefault }
        ?: state.profiles.firstOrNull()
    val resolved = activeProfile?.let { ProviderIdentityResolver.resolve(it) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Compact status summary banner card
        NeumorphicCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 24.dp,
            elevation = 7.dp,
            contentPadding = PaddingValues(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = resolved?.providerName ?: "ZENITH Core",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        ),
                        color = NeuNavy
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = resolved?.modelDisplayName ?: "Configure an AI provider to begin",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuMutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                NeumorphicStatusBadge(
                    label = resolved?.connectionLabel ?: "Setup",
                    tone = when {
                        resolved?.isConnected == true -> StatusBadgeTone.SUCCESS
                        resolved?.isError == true -> StatusBadgeTone.ERROR
                        else -> StatusBadgeTone.ACCENT
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NeumorphicStatusBadge(
                    label = "${state.profiles.count { it.enabled }} Active AI",
                    tone = StatusBadgeTone.ACCENT,
                    showDot = false
                )
                NeumorphicStatusBadge(
                    label = if (bubbleRunning) "Orb Active" else "Orb Off",
                    tone = if (bubbleRunning) StatusBadgeTone.SUCCESS else StatusBadgeTone.NEUTRAL,
                    showDot = bubbleRunning
                )
                NeumorphicStatusBadge(
                    label = if (wakeRunning) "Wake Word On" else "Wake Word Off",
                    tone = if (wakeRunning) StatusBadgeTone.VIOLET else StatusBadgeTone.NEUTRAL,
                    showDot = wakeRunning
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // 7 Clean Canonical Category Badges
        NeumorphicCategoryTile(
            title = SettingsCategory.AI_AND_BRAIN.title,
            subtitle = "Providers, default & fallback models, style & prompt",
            icon = Icons.Rounded.Psychology,
            accentColor = NeuAccentBlue,
            statusLabel = resolved?.providerName ?: "${state.profiles.size} Saved",
            statusTone = if (resolved?.isConnected == true) StatusBadgeTone.SUCCESS else StatusBadgeTone.ACCENT,
            onClick = { onSelectCategory(SettingsCategory.AI_AND_BRAIN) }
        )

        NeumorphicCategoryTile(
            title = SettingsCategory.MEMORY.title,
            subtitle = "Personal memory recall, privacy & Memory Vault",
            icon = Icons.Rounded.Memory,
            accentColor = NeuAccentViolet,
            statusLabel = if (state.settings.memoryEnabled) "Active" else "Paused",
            statusTone = if (state.settings.memoryEnabled) StatusBadgeTone.SUCCESS else StatusBadgeTone.NEUTRAL,
            onClick = { onSelectCategory(SettingsCategory.MEMORY) }
        )

        NeumorphicCategoryTile(
            title = SettingsCategory.AUTOMATION_DEVICE.title,
            subtitle = "Android control, Accessibility, Notifications & Contacts",
            icon = Icons.Rounded.Bolt,
            accentColor = Color(0xFF0E9F82),
            statusLabel = if (state.settings.automationEnabled) "Active" else "Paused",
            statusTone = if (state.settings.automationEnabled) StatusBadgeTone.SUCCESS else StatusBadgeTone.NEUTRAL,
            onClick = { onSelectCategory(SettingsCategory.AUTOMATION_DEVICE) }
        )

        NeumorphicCategoryTile(
            title = SettingsCategory.VOICE_ASSISTANT.title,
            subtitle = "Voice engine, ElevenLabs, Wake Word & Floating Orb",
            icon = Icons.Rounded.GraphicEq,
            accentColor = NeuAccentBlue,
            statusLabel = if (state.settings.elevenLabsEnabled) "ElevenLabs" else "Device TTS",
            statusTone = if (state.settings.elevenLabsEnabled) StatusBadgeTone.VIOLET else StatusBadgeTone.ACCENT,
            onClick = { onSelectCategory(SettingsCategory.VOICE_ASSISTANT) }
        )

        NeumorphicCategoryTile(
            title = SettingsCategory.APPEARANCE.title,
            subtitle = "Light neomorphic accents, colors & motion",
            icon = Icons.Rounded.Palette,
            accentColor = NeuAccentViolet,
            statusLabel = state.settings.themeStyle.displayName,
            statusTone = StatusBadgeTone.NEUTRAL,
            onClick = { onSelectCategory(SettingsCategory.APPEARANCE) }
        )

        NeumorphicCategoryTile(
            title = SettingsCategory.PRIVACY_SECURITY.title,
            subtitle = "Encrypted keys, permissions & on-device data",
            icon = Icons.Rounded.Shield,
            accentColor = Color(0xFF2E6FD9),
            statusLabel = "AES-256",
            statusTone = StatusBadgeTone.SUCCESS,
            onClick = { onSelectCategory(SettingsCategory.PRIVACY_SECURITY) }
        )

        NeumorphicCategoryTile(
            title = SettingsCategory.ABOUT.title,
            subtitle = "Version ${BuildConfig.VERSION_NAME}, diagnostics & updates",
            icon = Icons.Rounded.Info,
            accentColor = NeuMutedText,
            statusLabel = "v${BuildConfig.VERSION_NAME}",
            statusTone = StatusBadgeTone.NEUTRAL,
            onClick = { onSelectCategory(SettingsCategory.ABOUT) }
        )

        Spacer(modifier = Modifier.height(22.dp))
    }
}

// ============================================================================
// 1. AI & BRAIN (Single Canonical AI Provider Manager + Brain Configuration)
// ============================================================================
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiAndBrainSettingsPage(
    state: GatewaySettingsUiState,
    viewModel: SettingsViewModel
) {
    var showEditorForm by remember { mutableStateOf(false) }
    var promptDraft by remember(state.settings.customSystemPrompt) {
        mutableStateOf(state.settings.customSystemPrompt)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Section A: AI Providers Header + Add Provider Trigger
        NeumorphicSectionHeader(
            title = "AI Providers",
            icon = Icons.Rounded.AutoAwesome,
            iconTint = NeuAccentBlue,
            actionText = if (showEditorForm) "Close Form" else "Add Provider",
            onActionClick = {
                if (showEditorForm) {
                    viewModel.cancelEditing()
                    showEditorForm = false
                } else {
                    viewModel.cancelEditing()
                    showEditorForm = true
                }
            }
        )

        // Compact Connection Mode & Auto-Fallback Bar
        NeumorphicCard(contentPadding = PaddingValues(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ConnectionMode.entries.forEach { mode ->
                    val selected = state.settings.connectionMode == mode
                    FilterChip(
                        selected = selected,
                        onClick = { viewModel.setConnectionMode(mode) },
                        label = {
                            Text(
                                text = if (mode == ConnectionMode.DIRECT_API) "Direct API" else "Gateway",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NeuAccentBlue,
                            selectedLabelColor = Color.White,
                            containerColor = Color(0xFFE4ECFE),
                            labelColor = NeuNavy
                        ),
                        border = null,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            NeumorphicSwitchRow(
                title = "Automatic Fallback Model",
                subtitle = "Switch automatically to backup providers if the active provider fails.",
                checked = state.settings.fallbackEnabled,
                onCheckedChange = viewModel::setFallbackEnabled
            )
        }

        // Collapsible Add / Edit Provider Form (Clean & Uncluttered)
        if (showEditorForm || state.form.editingProfileId != null) {
            ProviderEditorCard(
                state = state,
                viewModel = viewModel,
                onDone = { showEditorForm = false }
            )
        }

        // Saved Providers List (Recognizable Brand Identity)
        if (state.profiles.isEmpty()) {
            NeumorphicCard {
                Text(
                    text = "No AI providers saved yet. Tap \"Add Provider\" to configure DeepSeek, OpenAI, Claude, Gemini, or MiniMax.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NeuMutedText
                )
            }
        } else {
            state.profiles.forEach { profile ->
                val isActive = profile.id == state.settings.activeProviderId
                val isTesting = state.testingProfileId == profile.id
                val maskedKey = state.maskedKeys[profile.id].orEmpty()

                RecognizableProviderCard(
                    profile = profile,
                    isActive = isActive,
                    isTesting = isTesting,
                    maskedKey = maskedKey,
                    onSetDefault = {
                        viewModel.setDefault(profile.id)
                        viewModel.useNow(profile.id)
                    },
                    onTest = { viewModel.testProfile(profile.id) },
                    onEdit = {
                        viewModel.startEditing(profile)
                        showEditorForm = true
                    },
                    onToggleEnabled = { viewModel.toggleEnabled(profile) },
                    onToggleFallback = { viewModel.toggleFallback(profile.id) },
                    onDelete = { viewModel.deleteProfile(profile.id) }
                )
            }
        }

        // Section B: Brain Language, Response Style & Context
        NeumorphicSectionHeader(
            title = "Brain & Conversation",
            icon = Icons.Rounded.Psychology,
            iconTint = NeuAccentViolet
        )

        NeumorphicCard(contentPadding = PaddingValues(16.dp)) {
            Text(
                text = "Brain Language",
                style = MaterialTheme.typography.titleSmall,
                color = NeuNavy
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BrainLanguage.entries.forEach { lang ->
                    val sel = state.settings.preferredLanguage == lang
                    FilterChip(
                        selected = sel,
                        onClick = { viewModel.setPreferredLanguage(lang) },
                        label = { Text(lang.displayName, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NeuAccentBlue,
                            selectedLabelColor = Color.White,
                            containerColor = Color(0xFFE4ECFE),
                            labelColor = NeuNavy
                        ),
                        border = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            NeumorphicDivider()
            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Response Style",
                style = MaterialTheme.typography.titleSmall,
                color = NeuNavy
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ResponseStyle.entries.forEach { style ->
                    val sel = state.settings.responseStyle == style
                    FilterChip(
                        selected = sel,
                        onClick = { viewModel.setResponseStyle(style) },
                        label = { Text(style.displayName, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NeuAccentViolet,
                            selectedLabelColor = Color.White,
                            containerColor = Color(0xFFE9E6FF),
                            labelColor = NeuNavy
                        ),
                        border = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            NeumorphicDivider()
            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Conversation Context",
                    style = MaterialTheme.typography.titleSmall,
                    color = NeuNavy
                )
                NeumorphicStatusBadge(
                    label = "${state.settings.contextMessageLimit} messages",
                    tone = StatusBadgeTone.ACCENT,
                    showDot = false
                )
            }
            Slider(
                value = state.settings.contextMessageLimit.toFloat(),
                onValueChange = { viewModel.setContextMessageLimit(it.roundToInt()) },
                valueRange = 4f..30f,
                steps = 12,
                colors = SliderDefaults.colors(
                    thumbColor = NeuAccentBlue,
                    activeTrackColor = NeuAccentBlue,
                    inactiveTrackColor = NeuShadowDark
                )
            )

            Spacer(modifier = Modifier.height(8.dp))
            NeumorphicDivider()
            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Custom System Prompt",
                style = MaterialTheme.typography.titleSmall,
                color = NeuNavy
            )
            Spacer(modifier = Modifier.height(8.dp))
            NeumorphicInputField(
                value = promptDraft,
                onValueChange = { promptDraft = it },
                placeholder = "Optional custom instructions for ZENITH...",
                singleLine = false,
                maxLines = 4
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { viewModel.setCustomSystemPrompt(promptDraft) },
                    colors = ButtonDefaults.buttonColors(containerColor = NeuAccentBlue),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save Prompt", color = Color.White)
                }
                OutlinedButton(
                    onClick = {
                        promptDraft = ""
                        viewModel.resetSystemPrompt()
                    },
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Reset", color = NeuNavy)
                }
            }
        }

        Spacer(modifier = Modifier.height(22.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecognizableProviderCard(
    profile: ProviderProfile,
    isActive: Boolean,
    isTesting: Boolean,
    maskedKey: String,
    onSetDefault: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onToggleEnabled: () -> Unit,
    onToggleFallback: () -> Unit,
    onDelete: () -> Unit
) {
    val identity = remember(profile) { ProviderIdentityResolver.resolve(profile) }
    val brandAccent = ZenithDesign.brandAccent(identity.brand)
    val isDefaultOrActive = profile.isDefault || isActive

    NeumorphicCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 22.dp,
        elevation = if (isDefaultOrActive) 8.dp else 5.dp,
        contentPadding = PaddingValues(15.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(brandAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = identity.brand.monogram,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp
                    ),
                    color = brandAccent
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = identity.providerName,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        ),
                        color = NeuNavy,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isDefaultOrActive) {
                        NeumorphicStatusBadge(
                            label = "Default",
                            tone = StatusBadgeTone.ACCENT,
                            showDot = false
                        )
                    }
                    if (profile.fallbackPriority > 0) {
                        NeumorphicStatusBadge(
                            label = "Fallback",
                            tone = StatusBadgeTone.VIOLET,
                            showDot = false
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = identity.modelDisplayName,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = NeuMutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            NeumorphicStatusBadge(
                label = if (isTesting) "Testing..." else identity.connectionLabel,
                tone = when {
                    isTesting -> StatusBadgeTone.ACCENT
                    identity.isConnected -> StatusBadgeTone.SUCCESS
                    identity.isError -> StatusBadgeTone.ERROR
                    !profile.enabled -> StatusBadgeTone.NEUTRAL
                    else -> StatusBadgeTone.WARNING
                }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = null,
                    tint = NeuMutedText,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = if (maskedKey.isNotBlank()) "Key: $maskedKey" else "Key: Not Set",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeuMutedText
                )
            }
            if (!profile.lastStatusDetail.isNullOrBlank() && identity.isError) {
                Text(
                    text = profile.lastStatusDetail.take(42),
                    style = MaterialTheme.typography.labelSmall,
                    color = NeuError,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        NeumorphicDivider()
        Spacer(modifier = Modifier.height(10.dp))

        // Compact Provider Management Controls
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!isDefaultOrActive) {
                CompactActionChip(
                    label = "Set Default",
                    accent = NeuAccentBlue,
                    onClick = onSetDefault
                )
            }
            CompactActionChip(
                label = if (isTesting) "Testing..." else "Test",
                accent = NeuSuccessGreen,
                onClick = onTest
            )
            CompactActionChip(
                label = "Edit",
                accent = NeuNavy,
                onClick = onEdit
            )
            CompactActionChip(
                label = if (profile.enabled) "Disable" else "Enable",
                accent = if (profile.enabled) NeuWarning else NeuSuccessGreen,
                onClick = onToggleEnabled
            )
            CompactActionChip(
                label = if (profile.fallbackPriority > 0) "Unset Fallback" else "Set Fallback",
                accent = NeuAccentViolet,
                onClick = onToggleFallback
            )
            CompactActionChip(
                label = "Delete",
                accent = NeuError,
                onClick = onDelete
            )
        }
    }
}

@Composable
private fun CompactActionChip(
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .neumorphicRaised(
                cornerRadius = 12.dp,
                elevation = 3.dp,
                backgroundColor = Color(0xFFF4F7FF)
            )
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp
            ),
            color = accent
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderEditorCard(
    state: GatewaySettingsUiState,
    viewModel: SettingsViewModel,
    onDone: () -> Unit
) {
    val form = state.form
    val isEditing = form.editingProfileId != null

    NeumorphicCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 22.dp,
        contentPadding = PaddingValues(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (isEditing) "Edit AI Provider" else "Add AI Provider",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = NeuNavy
            )
            TextButton(onClick = {
                viewModel.cancelEditing()
                onDone()
            }) {
                Text("Cancel", color = NeuMutedText)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text("Select Provider Preset", style = MaterialTheme.typography.labelMedium, color = NeuMutedText)
        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ProviderType.entries.forEach { type ->
                val sel = form.providerType == type
                FilterChip(
                    selected = sel,
                    onClick = { viewModel.selectProviderType(type) },
                    label = { Text(type.displayName, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = NeuAccentBlue,
                        selectedLabelColor = Color.White,
                        containerColor = Color(0xFFE4ECFE),
                        labelColor = NeuNavy
                    ),
                    border = null
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        NeumorphicInputField(
            value = form.displayName,
            onValueChange = { v -> viewModel.updateForm { it.copy(displayName = v) } },
            placeholder = "Display Name (e.g., DeepSeek, Claude, OpenAI)"
        )
        Spacer(modifier = Modifier.height(8.dp))
        NeumorphicInputField(
            value = form.baseUrl,
            onValueChange = { v -> viewModel.updateForm { it.copy(baseUrl = v) } },
            placeholder = "Base URL (e.g., https://api.deepseek.com/v1)"
        )
        Spacer(modifier = Modifier.height(8.dp))
        NeumorphicInputField(
            value = form.modelName,
            onValueChange = { v -> viewModel.updateForm { it.copy(modelName = v) } },
            placeholder = "Model ID (e.g., deepseek-chat, gpt-4.1)"
        )
        Spacer(modifier = Modifier.height(8.dp))
        NeumorphicInputField(
            value = form.newApiKey,
            onValueChange = { v -> viewModel.updateForm { it.copy(newApiKey = v) } },
            placeholder = if (isEditing) "Enter new API key (leave blank to keep saved)" else "API Key (stored encrypted)"
        )

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Auth Method", style = MaterialTheme.typography.labelMedium, color = NeuMutedText)
            TextButton(onClick = viewModel::fetchModelsForForm, enabled = !state.fetchingModels) {
                if (state.fetchingModels) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text("Fetch Models", color = NeuAccentBlue, fontSize = 12.sp)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AuthMethod.entries.forEach { method ->
                FilterChip(
                    selected = form.authMethod == method,
                    onClick = { viewModel.selectAuthMethod(method) },
                    label = { Text(method.displayName, fontSize = 11.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = NeuAccentViolet,
                        selectedLabelColor = Color.White,
                        containerColor = Color(0xFFE9E6FF),
                        labelColor = NeuNavy
                    ),
                    border = null
                )
            }
        }

        if (state.discoveredModels.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.discoveredModels.take(10).forEach { modelId ->
                    FilterChip(
                        selected = form.modelName == modelId,
                        onClick = { viewModel.updateForm { it.copy(modelName = modelId) } },
                        label = { Text(modelId, fontSize = 11.sp, maxLines = 1) },
                        border = null
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        NeumorphicButton(
            text = if (isEditing) "Update Provider" else "Save Provider",
            onClick = {
                viewModel.saveProviderProfile()
                onDone()
            },
            isPrimary = true,
            leadingIcon = Icons.Rounded.CheckCircle,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
// ============================================================================
// 2. MEMORY SETTINGS (Canonical Memory Controls -> Navigates to Memory Vault)
// ============================================================================
@Composable
private fun MemorySettingsPage(
    state: GatewaySettingsUiState,
    viewModel: SettingsViewModel,
    onOpenMemoryVault: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeumorphicCard(contentPadding = PaddingValues(16.dp)) {
            NeumorphicSwitchRow(
                title = "Intelligent Personal Memory",
                subtitle = "Allow ZENITH to recall your profile, preferences, projects, and saved facts across chats.",
                checked = state.settings.memoryEnabled,
                onCheckedChange = viewModel::setMemoryEnabled,
                icon = Icons.Rounded.Memory,
                accentColor = NeuAccentViolet
            )
            Spacer(modifier = Modifier.height(10.dp))
            NeumorphicDivider()
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Memory Privacy",
                style = MaterialTheme.typography.titleSmall,
                color = NeuNavy
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "All memories are stored locally in your on-device Room database and are only injected when Personal Memory is enabled.",
                style = MaterialTheme.typography.bodySmall,
                color = NeuMutedText
            )
        }

        NeumorphicCategoryTile(
            title = "Open Memory Vault",
            subtitle = "View, search, edit, or delete saved personal memories",
            icon = Icons.Rounded.Memory,
            accentColor = NeuAccentBlue,
            statusLabel = "Manage",
            statusTone = StatusBadgeTone.ACCENT,
            onClick = onOpenMemoryVault
        )
    }
}

// ============================================================================
// 3. AUTOMATION & DEVICE (Links to Canonical Automation & Routines Screens)
// ============================================================================
@Composable
private fun AutomationDeviceSettingsPage(
    state: GatewaySettingsUiState,
    viewModel: SettingsViewModel,
    onOpenAutomation: () -> Unit,
    onOpenRoutines: () -> Unit
) {
    val accessibilityActive = ZenithAccessibilityService.instance != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeumorphicCard(contentPadding = PaddingValues(16.dp)) {
            NeumorphicSwitchRow(
                title = "Android Automation Engine",
                subtitle = "Enable app launching, UI navigation, alarms, timers, and system controls.",
                checked = state.settings.automationEnabled,
                onCheckedChange = viewModel::setAutomationEnabled,
                icon = Icons.Rounded.Bolt,
                accentColor = Color(0xFF0E9F82)
            )
        }

        NeumorphicCategoryTile(
            title = "Device Permissions & System Controls",
            subtitle = "Accessibility, Notification Access, Contacts, Files & Gallery",
            icon = Icons.Rounded.Tune,
            accentColor = NeuAccentBlue,
            statusLabel = if (accessibilityActive) "Connected" else "Setup",
            statusTone = if (accessibilityActive) StatusBadgeTone.SUCCESS else StatusBadgeTone.WARNING,
            onClick = onOpenAutomation
        )

        NeumorphicCategoryTile(
            title = "Scheduled Routines",
            subtitle = "Manage automated daily briefings and timed triggers",
            icon = Icons.Rounded.Schedule,
            accentColor = NeuAccentViolet,
            statusLabel = "Open",
            statusTone = StatusBadgeTone.ACCENT,
            onClick = onOpenRoutines
        )
    }
}

// ============================================================================
// 4. VOICE & ASSISTANT (Single Canonical Location for Speech, ElevenLabs,
//    Wake Word & Morphic Floating Assistant)
// ============================================================================
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceAssistantSettingsPage(
    state: GatewaySettingsUiState,
    viewModel: SettingsViewModel
) {
    val context = LocalContext.current
    val bubbleRunning by ZenithFloatingBubbleService.isRunning.collectAsStateWithLifecycle()
    val wakeRunning by ZenithWakeWordService.isRunning.collectAsStateWithLifecycle()

    var elEnabled by remember(state.settings.elevenLabsEnabled) { mutableStateOf(state.settings.elevenLabsEnabled) }
    var elKey by remember(state.settings.elevenLabsApiKey) { mutableStateOf(state.settings.elevenLabsApiKey) }
    var elVoiceId by remember(state.settings.elevenLabsVoiceId) { mutableStateOf(state.settings.elevenLabsVoiceId) }
    var elModelId by remember(state.settings.elevenLabsModelId) { mutableStateOf(state.settings.elevenLabsModelId) }
    var elStatus by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hands-Free & Floating Morphic Orb
        NeumorphicSectionHeader(
            title = "Assistant Modes",
            icon = Icons.Rounded.BubbleChart,
            iconTint = NeuAccentBlue
        )

        NeumorphicCard(contentPadding = PaddingValues(16.dp)) {
            NeumorphicSwitchRow(
                title = "Morphic Floating Assistant",
                subtitle = if (bubbleRunning) "Active over all apps • Tap to speak, drag to reposition." else "Off • Show animated Morphic AI Orb for instant access.",
                checked = bubbleRunning,
                onCheckedChange = { enable ->
                    if (enable) {
                        if (!Settings.canDrawOverlays(context)) {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        } else {
                            ZenithFloatingBubbleService.start(context)
                            viewModel.setFloatingBubbleEnabled(true)
                        }
                    } else {
                        ZenithFloatingBubbleService.stop(context)
                        viewModel.setFloatingBubbleEnabled(false)
                    }
                },
                icon = Icons.Rounded.BubbleChart,
                accentColor = NeuAccentBlue
            )

            Spacer(modifier = Modifier.height(8.dp))
            NeumorphicDivider()
            Spacer(modifier = Modifier.height(8.dp))

            NeumorphicSwitchRow(
                title = "Hands-Free Wake Word",
                subtitle = if (wakeRunning) "Listening for \"Hey Zenith\" in background." else "Off • Enable voice activation without tapping.",
                checked = wakeRunning,
                onCheckedChange = { enable ->
                    if (enable) {
                        val hasMic = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            ZenithWakeWordService.start(context)
                            viewModel.setWakeWordEnabled(true)
                        }
                    } else {
                        ZenithWakeWordService.stop(context)
                        viewModel.setWakeWordEnabled(false)
                    }
                },
                icon = Icons.Rounded.RecordVoiceOver,
                accentColor = NeuAccentViolet
            )

            Spacer(modifier = Modifier.height(8.dp))
            NeumorphicDivider()
            Spacer(modifier = Modifier.height(8.dp))

            NeumorphicSwitchRow(
                title = "Continuous Voice Conversation",
                subtitle = "Keep listening for follow-up commands automatically after ZENITH replies.",
                checked = state.settings.continuousVoiceMode,
                onCheckedChange = viewModel::setContinuousVoiceMode
            )
        }

        // Speech & Language Settings
        NeumorphicSectionHeader(
            title = "Speech & Language",
            icon = Icons.AutoMirrored.Rounded.VolumeUp,
            iconTint = NeuAccentBlue
        )

        NeumorphicCard(contentPadding = PaddingValues(16.dp)) {
            Text("Voice Language", style = MaterialTheme.typography.titleSmall, color = NeuNavy)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VoiceLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = state.settings.voiceLanguage == lang,
                        onClick = { viewModel.setVoiceLanguage(lang) },
                        label = { Text(lang.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NeuAccentBlue,
                            selectedLabelColor = Color.White,
                            containerColor = Color(0xFFE4ECFE),
                            labelColor = NeuNavy
                        ),
                        border = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Speech Rate", style = MaterialTheme.typography.titleSmall, color = NeuNavy)
                NeumorphicStatusBadge(
                    label = "${"%.2f".format(state.settings.ttsSpeechRate)}x",
                    tone = StatusBadgeTone.ACCENT,
                    showDot = false
                )
            }
            Slider(
                value = state.settings.ttsSpeechRate,
                onValueChange = viewModel::setTtsSpeechRate,
                valueRange = 0.6f..1.6f,
                colors = SliderDefaults.colors(
                    thumbColor = NeuAccentBlue,
                    activeTrackColor = NeuAccentBlue,
                    inactiveTrackColor = NeuShadowDark
                )
            )

            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = viewModel::testTtsVoice,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = NeuAccentBlue)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Test Device Voice", color = NeuNavy)
            }
        }

        // Canonical ElevenLabs Voice Engine
        NeumorphicSectionHeader(
            title = "ElevenLabs Neural Voice",
            icon = Icons.Rounded.GraphicEq,
            iconTint = NeuAccentViolet
        )

        NeumorphicCard(contentPadding = PaddingValues(16.dp)) {
            NeumorphicSwitchRow(
                title = "Enable ElevenLabs Voice",
                subtitle = if (elEnabled && elKey.isNotBlank() && elVoiceId.isNotBlank()) {
                    "Active • Speaking with your custom ElevenLabs voice."
                } else {
                    "Use neural ElevenLabs speech synthesis instead of device TTS."
                },
                checked = elEnabled,
                onCheckedChange = { checked ->
                    elEnabled = checked
                    viewModel.saveElevenLabsSettings(checked, elKey, elVoiceId, elModelId)
                }
            )

            Spacer(modifier = Modifier.height(10.dp))
            NeumorphicInputField(
                value = elKey,
                onValueChange = { elKey = it },
                placeholder = "ElevenLabs API Key"
            )
            Spacer(modifier = Modifier.height(8.dp))
            NeumorphicInputField(
                value = elVoiceId,
                onValueChange = { elVoiceId = it },
                placeholder = "Voice ID"
            )
            Spacer(modifier = Modifier.height(8.dp))
            NeumorphicInputField(
                value = elModelId,
                onValueChange = { elModelId = it },
                placeholder = "Model ID (default: eleven_multilingual_v2)"
            )

            if (!elStatus.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = elStatus.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuAccentBlue
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        elEnabled = true
                        viewModel.saveElevenLabsSettings(true, elKey, elVoiceId, elModelId)
                        elStatus = "ElevenLabs voice configuration saved."
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeuAccentBlue),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save & Enable", color = Color.White)
                }
                OutlinedButton(
                    onClick = {
                        elStatus = "Testing ElevenLabs voice..."
                        viewModel.testElevenLabsStrict(elKey, elVoiceId, elModelId) { _, msg ->
                            elStatus = msg
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Test Voice", color = NeuNavy)
                }
            }
        }

        Spacer(modifier = Modifier.height(22.dp))
    }
}

// ============================================================================
// 5. APPEARANCE
// ============================================================================
@Composable
private fun AppearanceSettingsPage(
    state: GatewaySettingsUiState,
    viewModel: SettingsViewModel
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeumorphicCard(contentPadding = PaddingValues(16.dp)) {
            Text(
                text = "Neumorphic Accent Theme",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = NeuNavy
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Choose your preferred accent palette across ZENITH's soft light neomorphic surfaces.",
                style = MaterialTheme.typography.bodySmall,
                color = NeuMutedText
            )
            Spacer(modifier = Modifier.height(14.dp))

            ZenithThemeStyle.entries.forEach { style ->
                val selected = state.settings.themeStyle == style
                val swatchColor = when (style) {
                    ZenithThemeStyle.NEON_CYAN -> NeuAccentBlue
                    ZenithThemeStyle.ELECTRIC_BLUE -> Color(0xFF3461E6)
                    ZenithThemeStyle.QUANTUM_PURPLE -> NeuAccentViolet
                }
                val friendlyName = when (style) {
                    ZenithThemeStyle.NEON_CYAN -> "Zenith Sky Blue"
                    ZenithThemeStyle.ELECTRIC_BLUE -> "Royal Cobalt"
                    ZenithThemeStyle.QUANTUM_PURPLE -> "Soft Violet"
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (selected) swatchColor.copy(alpha = 0.12f) else Color(0xFFE6EEFF))
                        .clickable { viewModel.setThemeStyle(style) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = friendlyName,
                            style = MaterialTheme.typography.titleSmall,
                            color = NeuNavy
                        )
                    }
                    if (selected) {
                        NeumorphicStatusBadge(label = "Active", tone = StatusBadgeTone.ACCENT, showDot = false)
                    }
                }
            }
        }
    }
}

// ============================================================================
// 6. PRIVACY & SECURITY
// ============================================================================
@Composable
private fun PrivacySecuritySettingsPage(
    state: GatewaySettingsUiState,
    onOpenAutomation: () -> Unit,
    onOpenMemoryVault: () -> Unit
) {
    val context = LocalContext.current
    val apiHubReport = remember { ZenithApiHub.getStatusReport(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeumorphicCard(contentPadding = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = NeuSuccessGreen)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Encrypted On-Device API Keys",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = NeuNavy
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "All AI API keys are encrypted with AES-256-GCM outside SQLite and always displayed masked across the UI.",
                style = MaterialTheme.typography.bodySmall,
                color = NeuMutedText
            )
            Spacer(modifier = Modifier.height(10.dp))
            NeumorphicStatusBadge(
                label = "${state.profiles.size} Saved Provider Profiles",
                tone = StatusBadgeTone.SUCCESS
            )
        }

        NeumorphicCategoryTile(
            title = "System & Automation Permissions",
            subtitle = "Review Accessibility, Notifications, Contacts & Overlay access",
            icon = Icons.Rounded.Shield,
            accentColor = NeuAccentBlue,
            onClick = onOpenAutomation
        )

        NeumorphicCategoryTile(
            title = "Local Personal Data & Memory",
            subtitle = "Inspect or erase locally stored memories in Memory Vault",
            icon = Icons.Rounded.Memory,
            accentColor = NeuAccentViolet,
            onClick = onOpenMemoryVault
        )

        NeumorphicCard(contentPadding = PaddingValues(16.dp)) {
            Text(
                text = "External Tool Connectors",
                style = MaterialTheme.typography.titleSmall,
                color = NeuNavy
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = apiHubReport,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                color = NeuMutedText
            )
        }

        Spacer(modifier = Modifier.height(22.dp))
    }
}
// ============================================================================
// 7. ABOUT ZENITH
// ============================================================================
@Composable
private fun AboutZenithSettingsPage(
    state: GatewaySettingsUiState,
    onOpenUpdates: () -> Unit
) {
    val accessibilityOk = ZenithAccessibilityService.instance != null
    val bubbleRunning by ZenithFloatingBubbleService.isRunning.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeumorphicCard(contentPadding = PaddingValues(18.dp)) {
            Text(
                text = "ZENITH Personal AI Assistant",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = NeuNavy
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodyMedium,
                color = NeuAccentBlue
            )
            Spacer(modifier = Modifier.height(12.dp))
            NeumorphicDivider()
            Spacer(modifier = Modifier.height(12.dp))

            DiagnosticRow("Configured AI Providers", "${state.profiles.size} (${state.profiles.count { it.enabled }} enabled)")
            DiagnosticRow("Accessibility Service", if (accessibilityOk) "Connected" else "Inactive")
            DiagnosticRow("Morphic Floating Orb", if (bubbleRunning) "Running" else "Off")
            DiagnosticRow("Memory Engine", if (state.settings.memoryEnabled) "Active" else "Paused")
        }

        NeumorphicCategoryTile(
            title = "Software Updates",
            subtitle = "Check GitHub Releases for the latest ZENITH APK",
            icon = Icons.Rounded.SystemUpdate,
            accentColor = NeuAccentBlue,
            statusLabel = "Check",
            statusTone = StatusBadgeTone.ACCENT,
            onClick = onOpenUpdates
        )
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = NeuMutedText)
        Text(value, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = NeuNavy)
    }
}

@Composable
private fun StatusBannerCard(
    message: String,
    onDismiss: () -> Unit
) {
    NeumorphicCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        elevation = 4.dp,
        backgroundColor = Color(0xFFE1EEFF),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = NeuNavy,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Dismiss",
                tint = NeuMutedText,
                modifier = Modifier
                    .size(18.dp)
                    .clickable(onClick = onDismiss)
            )
        }
    }
}
