package com.zenith.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.ui.components.GlassCard
import com.zenith.assistant.viewmodel.AutomationViewModel

private val AutoGreen = Color(0xFF1EE6A8)
private val AutoAmber = Color(0xFFFFB74D)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationScreen(
    viewModel: AutomationViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val primary = MaterialTheme.colorScheme.primary

    // Always re-read actual Android OS service state when returning from system settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshLiveStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Android Automation Hub", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Phase 4 • Permission-Aware Controls",
                            style = MaterialTheme.typography.labelMedium,
                            color = primary
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = primary)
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (state.statusBanner != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = primary.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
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

            // Master Switch Card
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Bolt, contentDescription = null, tint = primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Enable Android Automation", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Allows ZENITH Brain to run app launch, alarm/timer, accessibility, and notification tools.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    Switch(
                        checked = state.permissions.automationMasterEnabled,
                        onCheckedChange = viewModel::setAutomationMasterEnabled
                    )
                }
            }

            // Live OS Permission Cards (reflects real system state, never fake)
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.TouchApp, contentDescription = null, tint = primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Accessibility Service", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (state.permissions.accessibilityServiceRunning)
                                    "CONNECTED • Global actions, screen reading & UI tap active."
                                else
                                    "NOT ENABLED • Required for Home/Back/Screen Read/Tap actions.",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.permissions.accessibilityServiceRunning) AutoGreen else AutoAmber
                            )
                        }
                    }
                    Switch(
                        checked = state.permissions.accessibilityServiceRunning,
                        onCheckedChange = { viewModel.openAccessibilitySettings() }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = viewModel::openAccessibilitySettings,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open Android Accessibility Settings")
                }
            }

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Notification Access", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (state.permissions.notificationListenerRunning)
                                    "CONNECTED • ${state.activeNotifications.size} active notification(s) visible."
                                else
                                    "NOT ENABLED • Required to read or dismiss device notifications.",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.permissions.notificationListenerRunning) AutoGreen else AutoAmber
                            )
                        }
                    }
                    Switch(
                        checked = state.permissions.notificationListenerRunning,
                        onCheckedChange = { viewModel.openNotificationAccessSettings() }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = viewModel::openNotificationAccessSettings,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open Notification Access Settings")
                }
            }

            // App Launcher & Clock Capabilities Summary
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("READY WITHOUT EXTRA OS SERVICES", style = MaterialTheme.typography.labelMedium, color = AutoGreen)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "• Launchable Apps Detected: ${state.installedAppCount}\n• Alarms & Timers: Android Clock Intent Ready\n• Device Settings Shortcuts: Ready\n• Ask ZENITH in Chat/Voice: \"Open YouTube\", \"Set a 5 minute timer\", \"Read my notifications\", or \"Go back\".",
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            // Live Notifications Preview (when enabled)
            if (state.activeNotifications.isNotEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("ACTIVE NOTIFICATIONS", style = MaterialTheme.typography.labelMedium, color = primary)
                    Spacer(modifier = Modifier.height(8.dp))
                    state.activeNotifications.take(8).forEach { n ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(n.title.ifBlank { n.packageName }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                if (n.text.isNotBlank()) {
                                    Text(n.text, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            IconButton(onClick = { viewModel.dismissNotification(n.key) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Dismiss", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}
