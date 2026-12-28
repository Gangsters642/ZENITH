package com.zenith.assistant.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.overlay.ZenithFloatingBubbleService
import com.zenith.assistant.ui.components.ZenithLogo
import com.zenith.assistant.ui.components.neumorphic.NeumorphicButton
import com.zenith.assistant.ui.components.neumorphic.NeumorphicCard
import com.zenith.assistant.ui.components.neumorphic.NeumorphicIconButton
import com.zenith.assistant.ui.components.neumorphic.NeumorphicMicrophoneButton
import com.zenith.assistant.ui.components.neumorphic.NeumorphicNavItem
import com.zenith.assistant.ui.components.neumorphic.NeumorphicNavigationBar
import com.zenith.assistant.ui.components.neumorphic.NeumorphicSectionHeader
import com.zenith.assistant.ui.components.neumorphic.NeumorphicStatusBadge
import com.zenith.assistant.ui.components.neumorphic.StatusBadgeTone
import com.zenith.assistant.ui.components.neumorphic.ZenithDesign
import com.zenith.assistant.ui.components.neumorphic.neumorphicRaised
import com.zenith.assistant.ui.navigation.ZenithRoutes
import com.zenith.assistant.ui.theme.NeuAccentBlue
import com.zenith.assistant.ui.theme.NeuAccentViolet
import com.zenith.assistant.ui.theme.NeuBackground
import com.zenith.assistant.ui.theme.NeuBackgroundSecondary
import com.zenith.assistant.ui.theme.NeuMutedText
import com.zenith.assistant.ui.theme.NeuNavy
import com.zenith.assistant.ui.theme.NeuShadowDark
import com.zenith.assistant.ui.theme.NeuSuccessGreen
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
    val bubbleRunning by ZenithFloatingBubbleService.isRunning.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val isOnline = remember(state.aiStatusText) {
        val low = state.aiStatusText.lowercase()
        !low.contains("offline") && !low.contains("no ai provider") && !low.contains("no provider")
    }

    // Intentional 4-destination bottom bar (no duplicate or secondary clutter)
    val navItems = remember {
        listOf(
            NeumorphicNavItem(ZenithRoutes.HOME, "Home", Icons.Rounded.Home),
            NeumorphicNavItem(ZenithRoutes.CHAT, "Chat", Icons.AutoMirrored.Rounded.Chat),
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
                    .padding(horizontal = ZenithDesign.ScreenHorizontalPadding, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // HEADER: Clean Brand Identity + Single Settings Button (zero clutter)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        ZenithLogo(size = 46.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "ZENITH",
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.8.sp
                                ),
                                color = NeuNavy
                            )
                            Text(
                                text = "Think. Assist. Automate.",
                                style = MaterialTheme.typography.labelMedium,
                                color = NeuAccentBlue
                            )
                        }
                    }

                    NeumorphicIconButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        onClick = onOpenSettings
                    )
                }

                // PRIORITY 1: AI CONVERSATION & STATUS
                AiStatusNeumorphicCard(
                    providerModelText = state.aiStatusText,
                    isOnline = isOnline,
                    greeting = state.greeting,
                    onClick = onOpenChat
                )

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

                // PRIORITY 2: MORPHIC FLOATING ASSISTANT (1-Tap Live Control)
                NeumorphicCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 22.dp,
                    elevation = 6.dp,
                    contentPadding = PaddingValues(horizontal = 15.dp, vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(NeuAccentBlue.copy(alpha = 0.22f), NeuAccentViolet.copy(alpha = 0.22f))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BubbleChart,
                                contentDescription = "Morphic Floating Assistant",
                                tint = NeuAccentBlue,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Floating Assistant",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = NeuNavy
                                )
                                NeumorphicStatusBadge(
                                    label = if (bubbleRunning) "Active" else "Off",
                                    tone = if (bubbleRunning) StatusBadgeTone.SUCCESS else StatusBadgeTone.NEUTRAL
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Morphic AI Orb over all apps for 1-tap voice control.",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp),
                                color = NeuMutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Switch(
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
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = NeuAccentBlue,
                                uncheckedThumbColor = Color.White,
                                uncheckedTrackColor = NeuShadowDark.copy(alpha = 0.75f),
                                uncheckedBorderColor = Color.Transparent
                            )
                        )
                    }
                }

                // PRIORITY 3: MEMORY VAULT (First-Class Home Feature)
                MemoryVaultFeatureCard(
                    memoryCount = state.memoryCount,
                    memoryEnabled = state.settings.memoryEnabled,
                    onClick = onOpenMemoryVault
                )

                // PRIORITY 4: QUICK ACTIONS
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NeumorphicSectionHeader(
                        title = "Quick Actions",
                        icon = Icons.Rounded.Bolt,
                        iconTint = NeuAccentBlue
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
                            subtitle = "Test speech",
                            icon = Icons.AutoMirrored.Rounded.VolumeUp,
                            accentColor = NeuAccentViolet,
                            badgeContainer = Color(0xFFE3DFFF),
                            modifier = Modifier.weight(1f),
                            onClick = viewModel::speakQuickTest
                        )
                    }
                }

                // PRIORITY 5: DEVICE AUTOMATION STATUS
                NeumorphicCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 22.dp,
                    elevation = 6.dp,
                    contentPadding = PaddingValues(horizontal = 15.dp, vertical = 14.dp),
                    onClick = onOpenAutomation
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFDFF4EC)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = "Device Automation",
                                tint = NeuSuccessGreen,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Device Automation",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = NeuNavy
                                )
                                NeumorphicStatusBadge(
                                    label = if (state.settings.automationEnabled) "Active" else "Paused",
                                    tone = if (state.settings.automationEnabled) StatusBadgeTone.SUCCESS else StatusBadgeTone.NEUTRAL
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Apps, Accessibility, Notifications & System Controls.",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                color = NeuMutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = NeuAccentBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun MemoryVaultFeatureCard(
    memoryCount: Int,
    memoryEnabled: Boolean,
    onClick: () -> Unit
) {
    NeumorphicCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 24.dp,
        elevation = 7.dp,
        contentPadding = PaddingValues(16.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFDCEBFF)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Memory,
                    contentDescription = "Memory Vault",
                    tint = NeuAccentBlue,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(13.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Memory Vault",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = NeuNavy
                    )
                    NeumorphicStatusBadge(
                        label = "$memoryCount Saved",
                        tone = if (memoryEnabled) StatusBadgeTone.ACCENT else StatusBadgeTone.NEUTRAL,
                        showDot = false
                    )
                }
                Text(
                    text = "On-device recall for your profile, preferences, facts, and goals.",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp, lineHeight = 16.sp),
                    color = NeuMutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                modifier = Modifier
                    .neumorphicRaised(
                        cornerRadius = 16.dp,
                        elevation = 4.dp,
                        backgroundColor = Color(0xFFF5F8FF)
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Open",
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
            ZenithCompanionAvatar(modifier = Modifier.size(64.dp))

            Spacer(modifier = Modifier.width(14.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = providerModelText,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.8.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = NeuAccentBlue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    NeumorphicStatusBadge(
                        label = if (isOnline) "Online" else "Offline",
                        tone = if (isOnline) StatusBadgeTone.SUCCESS else StatusBadgeTone.NEUTRAL
                    )
                }

                Text(
                    text = "$greeting, Commander.",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 17.5.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = NeuNavy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = "Tap to start an AI conversation.",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.2.sp),
                    color = NeuMutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ZenithCompanionAvatar(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .neumorphicRaised(
                cornerRadius = 32.dp,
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

            drawOval(
                brush = Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFCEDEF5))),
                topLeft = Offset(w * 0.14f, h * 0.70f),
                size = Size(w * 0.72f, h * 0.44f)
            )
            drawRoundRect(
                color = NeuNavy.copy(alpha = 0.85f),
                topLeft = Offset(w * 0.42f, h * 0.60f),
                size = Size(w * 0.16f, h * 0.14f),
                cornerRadius = CornerRadius(6f, 6f)
            )
            drawOval(
                brush = Brush.linearGradient(
                    colors = listOf(Color.White, Color(0xFFE1ECFF), Color(0xFFC4D6F2)),
                    start = Offset(w * 0.2f, h * 0.12f),
                    end = Offset(w * 0.8f, h * 0.68f)
                ),
                topLeft = Offset(w * 0.22f, h * 0.14f),
                size = Size(w * 0.56f, h * 0.50f)
            )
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
            drawCircle(color = Color(0xFF56C3FF), radius = w * 0.065f, center = Offset(w * 0.27f, h * 0.39f))
            drawCircle(color = Color.White.copy(alpha = 0.9f), radius = w * 0.03f, center = Offset(w * 0.27f, h * 0.39f))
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
        cornerRadius = 22.dp,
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
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(badgeContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accentColor,
                    modifier = Modifier.size(19.dp)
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
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = NeuMutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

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
