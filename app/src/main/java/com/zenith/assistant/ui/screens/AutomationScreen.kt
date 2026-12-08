package com.zenith.assistant.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PermContactCalendar
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SettingsBrightness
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val primary = MaterialTheme.colorScheme.primary

    val mediaPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { viewModel.refreshLiveStatus() }

    val contactsPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshLiveStatus() }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshLiveStatus()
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
                        Text("Android Automation & Permissions", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Full Personal Device Access Hub",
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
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

            // Master Automation Toggle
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
                                text = "Allows ZENITH Brain to control device hardware, storage, gallery, contacts, apps, and UI.",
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

            // Core OS Services
            PermissionControlCard(
                icon = Icons.Default.TouchApp,
                title = "Accessibility Service",
                granted = state.permissions.accessibilityServiceRunning,
                grantedText = "CONNECTED • Screen read, tap, scroll & background UI tasks active.",
                deniedText = "NOT ENABLED • Needed for tapping toggles & returning to ZENITH.",
                buttonLabel = "Open Accessibility Settings",
                onAction = viewModel::openAccessibilitySettings
            )

            PermissionControlCard(
                icon = Icons.Default.NotificationsActive,
                title = "Notification Access",
                granted = state.permissions.notificationListenerRunning,
                grantedText = "CONNECTED • ${state.activeNotifications.size} active notification(s).",
                deniedText = "NOT ENABLED • Needed to read/dismiss notifications.",
                buttonLabel = "Open Notification Access",
                onAction = viewModel::openNotificationAccessSettings
            )

            // Storage, Gallery, Contacts, Brightness, DND
            PermissionControlCard(
                icon = Icons.Default.FolderOpen,
                title = "All Files Storage",
                granted = state.devicePermissions.hasAllFilesAccess,
                grantedText = "GRANTED • ZENITH can list, read, and save files in storage.",
                deniedText = "NOT GRANTED • Tap to allow full phone storage access.",
                buttonLabel = "Grant All Files Access",
                onAction = { context.startActivity(viewModel.getAllFilesPermissionIntent()) }
            )

            PermissionControlCard(
                icon = Icons.Default.PhotoLibrary,
                title = "Gallery & Photos Access",
                granted = state.devicePermissions.hasMediaAccess,
                grantedText = "GRANTED • ZENITH can browse your recent photos & videos.",
                deniedText = "NOT GRANTED • Tap to allow Gallery & Media access.",
                buttonLabel = "Grant Gallery Access",
                onAction = {
                    val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
                    } else {
                        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                    }
                    mediaPermLauncher.launch(perms)
                }
            )

            PermissionControlCard(
                icon = Icons.Default.PermContactCalendar,
                title = "Contacts Access",
                granted = state.devicePermissions.hasContactsAccess,
                grantedText = "GRANTED • ZENITH can search your contacts in background.",
                deniedText = "NOT GRANTED • Tap to allow Contacts search.",
                buttonLabel = "Grant Contacts Access",
                onAction = { contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS) }
            )

            PermissionControlCard(
                icon = Icons.Default.SettingsBrightness,
                title = "Modify System Settings (Brightness)",
                granted = state.devicePermissions.hasWriteSettings,
                grantedText = "GRANTED • Silent background screen brightness active.",
                deniedText = "NOT GRANTED • Tap to allow silent brightness control.",
                buttonLabel = "Grant Modify Settings",
                onAction = { context.startActivity(viewModel.getWriteSettingsPermissionIntent()) }
            )

            PermissionControlCard(
                icon = Icons.Default.NotificationsActive,
                title = "Do Not Disturb (DND) Access",
                granted = state.devicePermissions.hasDndAccess,
                grantedText = "GRANTED • Silent background DND toggle active.",
                deniedText = "NOT GRANTED • Tap to allow silent DND control.",
                buttonLabel = "Grant DND Access",
                onAction = { context.startActivity(viewModel.getDndPermissionIntent()) }
            )

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("SILENT BACKGROUND TOOLS READY", style = MaterialTheme.typography.labelMedium, color = AutoGreen)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "• Volume (Media/Ring/Alarm/Mute) • Flashlight ON/OFF • Battery/Storage/RAM Status • Clipboard • Launch ${state.installedAppCount} Installed Apps • Alarms & Timers.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            if (state.activeNotifications.isNotEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("ACTIVE NOTIFICATIONS", style = MaterialTheme.typography.labelMedium, color = primary)
                    Spacer(modifier = Modifier.height(6.dp))
                    state.activeNotifications.take(6).forEach { n ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(n.title.ifBlank { n.packageName }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                if (n.text.isNotBlank()) Text(n.text, style = MaterialTheme.typography.bodyMedium)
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

@Composable
private fun PermissionControlCard(
    icon: ImageVector,
    title: String,
    granted: Boolean,
    grantedText: String,
    deniedText: String,
    buttonLabel: String,
    onAction: () -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(icon, contentDescription = null, tint = if (granted) AutoGreen else MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (granted) grantedText else deniedText,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (granted) AutoGreen else AutoAmber
                    )
                }
            }
            Switch(checked = granted, onCheckedChange = { onAction() })
        }
        if (!granted) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(onClick = onAction, modifier = Modifier.fillMaxWidth()) {
                Text(buttonLabel)
            }
        }
    }
}
