package com.zenith.assistant.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.ui.components.ZenithLogo
import com.zenith.assistant.ui.components.neumorphic.NeumorphicButton
import com.zenith.assistant.ui.components.neumorphic.NeumorphicCard
import com.zenith.assistant.ui.components.neumorphic.NeumorphicIconButton
import com.zenith.assistant.ui.components.neumorphic.NeumorphicMicrophoneButton
import com.zenith.assistant.ui.components.neumorphic.NeumorphicNavItem
import com.zenith.assistant.ui.components.neumorphic.NeumorphicNavigationBar
import com.zenith.assistant.ui.components.neumorphic.NeumorphicSectionHeader
import com.zenith.assistant.ui.components.neumorphic.neumorphicRaised
import com.zenith.assistant.ui.navigation.ZenithRoutes
import com.zenith.assistant.ui.theme.NeuAccentBlue
import com.zenith.assistant.ui.theme.NeuAccentViolet
import com.zenith.assistant.ui.theme.NeuBackground
import com.zenith.assistant.ui.theme.NeuBackgroundSecondary
import com.zenith.assistant.ui.theme.NeuMutedText
import com.zenith.assistant.ui.theme.NeuNavy
import com.zenith.assistant.ui.theme.NeuShadowDark
import com.zenith.assistant.ui.theme.NeuSuccessContainer
import com.zenith.assistant.ui.theme.NeuSuccessGreen
import com.zenith.assistant.ui.theme.NeuSuccessOnContainer
import com.zenith.assistant.ui.theme.NeuSurface
import com.zenith.assistant.viewmodel.HomeViewModel

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenChat: () -> Unit,
    onOpenVoice: () -> Unit,
    onOpenMemoryVault: () -> Unit,
    onOpenAutomation: () -> Unit = {},
    onOpenSettings: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isOnline = remember(state.aiStatusText) {
        val low = state.aiStatusText.lowercase()
        !low.contains("offline") && !low.contains("no provider")
    }

    val navItems = remember {
        listOf(
            NeumorphicNavItem(ZenithRoutes.HOME, "Home", Icons.Rounded.Home),
            NeumorphicNavItem(ZenithRoutes.CHAT, "Chat", Icons.AutoMirrored.Rounded.Chat),
            NeumorphicNavItem(ZenithRoutes.VOICE, "Voice", Icons.Rounded.Mic),
            NeumorphicNavItem(ZenithRoutes.MEMORY, "Memory", Icons.Rounded.Memory),
            NeumorphicNavItem(ZenithRoutes.SETTINGS, "Settings", Icons.Rounded.Settings)
        )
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
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                NeumorphicNavigationBar(
                    items = navItems,
                    selectedRoute = ZenithRoutes.HOME,
                    onSelect = { item ->
                        when (item.route) {
                            ZenithRoutes.CHAT -> onOpenChat()
                            ZenithRoutes.VOICE -> onOpenVoice()
                            ZenithRoutes.MEMORY -> onOpenMemoryVault()
                            ZenithRoutes.SETTINGS -> onOpenSettings()
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // 1. HEADER: Brand Logo + ZENITH + Tagline + Notifications & Settings
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        ZenithLogo(size = 48.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "ZENITH",
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontSize = 23.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.8.sp
                                ),
                                color = NeuNavy
                            )
                            Text(
                                text = "Think. Assist. Automate.",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = NeuAccentBlue
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NeumorphicIconButton(
                            icon = Icons.Rounded.Notifications,
                            contentDescription = "Notifications & Automation",
                            onClick = onOpenAutomation,
                            showBadgeDot = state.settings.automationEnabled
                        )
                        NeumorphicIconButton(
                            icon = Icons.Rounded.Settings,
                            contentDescription = "Settings",
                            onClick = onOpenSettings
                        )
                    }
                }

                // 2. AI STATUS CARD: Identity, Provider & Model, Online Pill, Greeting
                AiStatusNeumorphicCard(
                    providerModelText = state.aiStatusText,
                    isOnline = isOnline,
                    greeting = state.greeting,
                    onClick = onOpenSettings
                )

                // 3. VOICE ASSISTANT HERO: Animated Mic + Waveforms + Talk to Zenith Pill
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    NeumorphicMicrophoneButton(
                        state = state.orbState,
                        onClick = onOpenVoice
                    )

                    NeumorphicButton(
                        text = "Talk to Zenith",
                        onClick = onOpenVoice,
                        leadingIcon = Icons.Rounded.GraphicEq,
                        trailingIcon = Icons.Rounded.ChevronRight,
                        modifier = Modifier.fillMaxWidth(0.76f)
                    )
                }

                // 4. QUICK ACTIONS: Text Chat & Voice Test
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    NeumorphicSectionHeader(
                        title = "Quick Actions",
                        icon = Icons.Rounded.Bolt,
                        iconTint = NeuAccentBlue,
                        actionText = "See All",
                        onActionClick = onOpenAutomation
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        NeumorphicQuickActionCard(
                            title = "Text Chat",
                            subtitle = "Message Zenith",
                            icon = Icons.AutoMirrored.Rounded.Chat,
                            accentColor = NeuAccentBlue,
                            badgeContainer = Color(0xFFD6EAFF),
                            modifier = Modifier.weight(1f),
                            onClick = onOpenChat
                        )
                        NeumorphicQuickActionCard(
                            title = "Voice Test",
                            subtitle = "Test TTS engine",
                            icon = Icons.AutoMirrored.Rounded.VolumeUp,
                            accentColor = NeuAccentViolet,
                            badgeContainer = Color(0xFFE3DFFF),
                            modifier = Modifier.weight(1f),
                            onClick = viewModel::speakQuickTest
                        )
                    }
                }

                // 5. MODULES: Memory Vault & Android Automation
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    NeumorphicSectionHeader(
                        title = "Modules",
                        icon = Icons.Rounded.Widgets,
                        iconTint = NeuAccentBlue
                    )

                    NeumorphicModuleCard(
                        title = "Memory Vault • ${state.memoryCount} Saved",
                        description = "Local on-device recall for your profile, preferences, facts, and goals.",
                        actionLabel = "Manage",
                        icon = Icons.Rounded.Memory,
                        accentColor = NeuAccentBlue,
                        badgeContainer = Color(0xFFD6EAFF),
                        onClick = onOpenMemoryVault
                    )

                    NeumorphicModuleCard(
                        title = if (state.settings.automationEnabled) {
                            "Android Automation • Active"
                        } else {
                            "Android Automation • Paused"
                        },
                        description = "App launching, alarms/timers, Accessibility & Notification controls.",
                        actionLabel = "Configure",
                        icon = Icons.Rounded.Bolt,
                        accentColor = NeuAccentViolet,
                        badgeContainer = Color(0xFFE3DFFF),
                        onClick = onOpenAutomation
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun AiStatusNeumorphicCard(
    providerModelText: String,
    isOnline: Boolean,
    greeting: String,
    onClick: () -> Unit
) {
    NeumorphicCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 26.dp,
        elevation = 8.dp,
        contentPadding = PaddingValues(16.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ZenithCompanionAvatar(modifier = Modifier.size(66.dp))

            Spacer(modifier = Modifier.width(14.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(Color(0xFF72C6FF), NeuAccentBlue)
                                    )
                                )
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = providerModelText,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 15.sp
                            ),
                            color = NeuNavy.copy(alpha = 0.86f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(22.dp)
                            .background(NeuShadowDark.copy(alpha = 0.7f))
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    StatusBadgePill(isOnline = isOnline)
                }

                Text(
                    text = "$greeting, Commander.",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = NeuNavy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = "Your personal AI companion is standing by.",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                    color = NeuMutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun StatusBadgePill(isOnline: Boolean) {
    val bg = if (isOnline) NeuSuccessContainer else Color(0xFFE3E9F7)
    val dot = if (isOnline) NeuSuccessGreen else NeuMutedText
    val fg = if (isOnline) NeuSuccessOnContainer else NeuMutedText
    val label = if (isOnline) "Online" else "Offline"

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dot)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            ),
            color = fg
        )
    }
}

@Composable
private fun ZenithCompanionAvatar(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .neumorphicRaised(
                cornerRadius = 33.dp,
                elevation = 4.dp,
                backgroundColor = Color(0xFFE3EEFF)
            )
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFFFFFFFF), Color(0xFFD5E6FF), Color(0xFFC2DAFF))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Shoulders silhouette
            drawOval(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFFFFFFFF), Color(0xFFCEDEF5))
                ),
                topLeft = Offset(w * 0.14f, h * 0.70f),
                size = Size(w * 0.72f, h * 0.44f)
            )

            // Neck accent
            drawRoundRect(
                color = NeuNavy.copy(alpha = 0.85f),
                topLeft = Offset(w * 0.42f, h * 0.60f),
                size = Size(w * 0.16f, h * 0.14f),
                cornerRadius = CornerRadius(6f, 6f)
            )

            // Glossy white/silver helmet
            drawOval(
                brush = Brush.linearGradient(
                    colors = listOf(Color.White, Color(0xFFE1ECFF), Color(0xFFC4D6F2)),
                    start = Offset(w * 0.2f, h * 0.12f),
                    end = Offset(w * 0.8f, h * 0.68f)
                ),
                topLeft = Offset(w * 0.22f, h * 0.14f),
                size = Size(w * 0.56f, h * 0.50f)
            )

            // Dark navy futuristic visor
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF0C1C3D), Color(0xFF1A3A70)),
                    start = Offset(w * 0.30f, h * 0.28f),
                    end = Offset(w * 0.74f, h * 0.52f)
                ),
                topLeft = Offset(w * 0.32f, h * 0.27f),
                size = Size(w * 0.42f, h * 0.24f),
                cornerRadius = CornerRadius(w * 0.14f, w * 0.14f)
            )

            // Cyan ear-node highlight
            drawCircle(
                color = Color(0xFF56C3FF),
                radius = w * 0.065f,
                center = Offset(w * 0.27f, h * 0.39f)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.9f),
                radius = w * 0.03f,
                center = Offset(w * 0.27f, h * 0.39f)
            )

            // Visor specular glint
            drawRoundRect(
                color = Color(0xFF70D2FF).copy(alpha = 0.55f),
                topLeft = Offset(w * 0.38f, h * 0.31f),
                size = Size(w * 0.16f, h * 0.045f),
                cornerRadius = CornerRadius(8f, 8f)
            )
        }
    }
}

@Composable
private fun NeumorphicQuickActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    badgeContainer: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    NeumorphicCard(
        modifier = modifier,
        cornerRadius = 24.dp,
        elevation = 6.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(badgeContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = NeuNavy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = NeuMutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(4.dp))

            Box(
                modifier = Modifier
                    .size(24.dp)
                    .neumorphicRaised(
                        cornerRadius = 12.dp,
                        elevation = 3.dp,
                        backgroundColor = NeuSurface
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = NeuNavy.copy(alpha = 0.78f),
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
private fun NeumorphicModuleCard(
    title: String,
    description: String,
    actionLabel: String,
    icon: ImageVector,
    accentColor: Color,
    badgeContainer: Color,
    onClick: () -> Unit
) {
    NeumorphicCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 24.dp,
        elevation = 6.dp,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(badgeContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = NeuNavy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    ),
                    color = NeuMutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Row(
                modifier = Modifier
                    .neumorphicRaised(
                        cornerRadius = 18.dp,
                        elevation = 4.dp,
                        backgroundColor = Color(0xFFF5F8FF)
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp
                    ),
                    color = NeuNavy
                )
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = NeuAccentBlue,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}
