package com.zenith.assistant.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.ui.components.GlassCard
import com.zenith.assistant.overlay.ZenithFloatingBubbleService
import com.zenith.assistant.viewmodel.RoutinesViewModel

private val Phase5Green = Color(0xFF1EE6A8)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutinesScreen(
    viewModel: RoutinesViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val primary = MaterialTheme.colorScheme.primary
    var showAddDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var canDrawOverlays by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_RESUME) canDrawOverlays = Settings.canDrawOverlays(context)
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val wakePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            viewModel.toggleWakeWord(true)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Routines & Hands-Free", style = MaterialTheme.typography.titleMedium)
                        Text("Phase 5 • Wake-Word & Background Agent", style = MaterialTheme.typography.labelMedium, color = primary)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = primary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = primary,
                contentColor = MaterialTheme.colorScheme.background
            ) {
                Icon(Icons.Default.Add, contentDescription = "New Routine")
            }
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
                        Text(state.statusBanner.orEmpty(), style = MaterialTheme.typography.labelMedium, color = primary, modifier = Modifier.weight(1f))
                        TextButton(onClick = viewModel::dismissBanner) { Text("OK") }
                    }
                }
            }

            // Hands-Free Wake-Word Card
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = if (state.wakeWordRunning) Phase5Green else primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("\"Hey Zenith\" Wake-Word", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (state.wakeWordRunning) "ACTIVE • Foreground listener running."
                                else "OFF • Runs Android foreground mic service to wake ZENITH hands-free.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    Switch(
                        checked = state.wakeWordRunning,
                        onCheckedChange = { enable ->
                            if (enable) {
                                val perms = buildList {
                                    add(Manifest.permission.RECORD_AUDIO)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }.toTypedArray()
                                wakePermLauncher.launch(perms)
                            } else {
                                viewModel.toggleWakeWord(false)
                            }
                        }
                    )
                }
            }


            // Background Wake Permission (Display Over Other Apps)
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Background Wake (Display Over Apps)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (canDrawOverlays) "GRANTED • ZENITH can auto-open when closed on 'Hey Zenith'."
                            else "REQUIRED • Android 10–15 needs this permission to open ZENITH from background.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (canDrawOverlays) Phase5Green else MaterialTheme.colorScheme.error
                        )
                    }
                    Switch(
                        checked = canDrawOverlays,
                        onCheckedChange = {
                            val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(i)
                        }
                    )
                }
                if (!canDrawOverlays) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(i)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Allow Display Over Other Apps") }
                }
            }


            // Floating Galaxy Orb Bubble Toggle
            val bubbleRunning by ZenithFloatingBubbleService.isRunning.collectAsStateWithLifecycle()
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Floating Galaxy Bubble", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (bubbleRunning) "ACTIVE • Drag anywhere, drag to bottom X to close, tap to speak."
                            else "OFF • Shows animated galaxy orb over all apps for 1-tap voice control.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (bubbleRunning) Phase5Green else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = bubbleRunning,
                        onCheckedChange = { enable ->
                            if (enable) {
                                if (!Settings.canDrawOverlays(context)) {
                                    val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(i)
                                } else {
                                    ZenithFloatingBubbleService.start(context)
                                    viewModel.setFloatingBubblePref(true)
                                }
                            } else {
                                ZenithFloatingBubbleService.stop(context)
                                viewModel.setFloatingBubblePref(false)
                            }
                        }
                    )
                }
            }

            // Continuous Voice Loop Toggle
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Continuous Voice Mode", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Keep Voice mode ready for follow-up commands without tapping mic each time.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Switch(
                        checked = state.continuousVoiceMode,
                        onCheckedChange = viewModel::toggleContinuousVoice
                    )
                }
            }


            // ElevenLabs Realistic Voice Configuration
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                var apiKeyInput by remember(state.elevenLabsApiKey) { mutableStateOf(state.elevenLabsApiKey) }
                var voiceIdInput by remember(state.elevenLabsVoiceId) { mutableStateOf(state.elevenLabsVoiceId) }
                var modelInput by remember(state.elevenLabsModelId) { mutableStateOf(state.elevenLabsModelId) }
                var enabledInput by remember(state.elevenLabsEnabled) { mutableStateOf(state.elevenLabsEnabled) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("ElevenLabs Voice Engine", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (enabledInput && apiKeyInput.isNotBlank() && voiceIdInput.isNotBlank())
                                "ACTIVE • Speaking with your ElevenLabs Voice ID."
                            else
                                "Enter your ElevenLabs API Key & Voice ID for realistic voice replies.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (enabledInput && apiKeyInput.isNotBlank() && voiceIdInput.isNotBlank()) Phase5Green else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = enabledInput,
                        onCheckedChange = { checked ->
                            enabledInput = checked
                            viewModel.saveElevenLabsConfig(checked, apiKeyInput, voiceIdInput, modelInput)
                        }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = { Text("ElevenLabs API Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = voiceIdInput,
                    onValueChange = { voiceIdInput = it },
                    label = { Text("ElevenLabs Voice ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = modelInput,
                    onValueChange = { modelInput = it },
                    label = { Text("Model ID (default: eleven_multilingual_v2)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { viewModel.saveElevenLabsConfig(true, apiKeyInput, voiceIdInput, modelInput) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Save & Enable") }
                    OutlinedButton(
                        onClick = { viewModel.testElevenLabsVoice(apiKeyInput, voiceIdInput, modelInput) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Test Voice") }
                }
            }

            Text("SCHEDULED ROUTINES (${state.routines.size})", style = MaterialTheme.typography.labelMedium, color = primary)

            if (state.routines.isEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "No scheduled routines yet. Tap + or ask ZENITH Brain: \"Subah 8 baje daily briefing routine set kar do\".",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                state.routines.forEach { routine ->
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Schedule, contentDescription = null, tint = primary)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("${routine.name} • ${routine.formattedTime()}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(routine.prompt, style = MaterialTheme.typography.bodyMedium)
                                    if (routine.lastResult.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text("Last: ${routine.lastResult.take(120)}", style = MaterialTheme.typography.labelMedium, color = Phase5Green)
                                    }
                                }
                            }
                            Switch(checked = routine.enabled, onCheckedChange = { viewModel.toggleRoutine(routine.id, it) })
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                            IconButton(onClick = { viewModel.runRoutineNow(routine.id) }) {
                                Icon(Icons.Default.PlayArrow, contentDescription = "Run Now", tint = Phase5Green)
                            }
                            IconButton(onClick = { viewModel.deleteRoutine(routine.id) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var prompt by remember { mutableStateOf("") }
        var hourStr by remember { mutableStateOf("8") }
        var minStr by remember { mutableStateOf("0") }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("New Scheduled Routine") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Routine Name") }, singleLine = true)
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Instruction for ZENITH Brain") })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = hourStr, onValueChange = { hourStr = it.filter(Char::isDigit) }, label = { Text("Hour (0-23)") }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(value = minStr, onValueChange = { minStr = it.filter(Char::isDigit) }, label = { Text("Min (0-59)") }, modifier = Modifier.weight(1f), singleLine = true)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.createRoutine(name, prompt, hourStr.toIntOrNull() ?: 8, minStr.toIntOrNull() ?: 0)
                    showAddDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
            }
        )
    }
}
