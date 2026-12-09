package com.zenith.assistant.ui.screens
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import com.zenith.assistant.ui.navigation.ZenithNavigationBus
import com.zenith.assistant.voice.ZenithWakeWordService
import kotlinx.coroutines.delay

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.domain.model.VoiceOrbState
import com.zenith.assistant.ui.components.GlassCard
import com.zenith.assistant.ui.components.VoiceOrb
import com.zenith.assistant.viewmodel.VoiceViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceScreen(
    viewModel: VoiceViewModel,
    onNavigateBack: () -> Unit
) {
    val wakeContext = LocalContext.current
    val wakeTriggered by ZenithNavigationBus.pendingWakeWordActivation.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        ZenithWakeWordService.pauseForActiveMic(wakeContext)
        onDispose {
            ZenithWakeWordService.resumeAfterActiveMic(wakeContext)
        }
    }

    LaunchedEffect(wakeTriggered) {
        if (wakeTriggered && ZenithNavigationBus.consumeWakeWordSession()) {
            ZenithWakeWordService.pauseForActiveMic(wakeContext)
            delay(950L)
            viewModel.startListening()
        }
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startListening()
        } else {
            viewModel.reportPermissionDenied()
        }
    }

    fun requestMicAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            viewModel.startListening()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val stateCaption = when (state.orbState) {
        VoiceOrbState.IDLE -> "IDLE • READY"
        VoiceOrbState.LISTENING -> "LISTENING..."
        VoiceOrbState.PROCESSING -> "PROCESSING..."
        VoiceOrbState.SPEAKING -> "SPEAKING..."
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("ZENITH Voice", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = state.settings.voiceLanguage.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        viewModel.stopListening()
                        viewModel.stopSpeaking()
                        onNavigateBack()
                    }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (!state.isSpeechAvailable) {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                ) {
                    Text(
                        text = "Speech Recognition Unavailable",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "No Android speech recognition service was detected on this device. Install or enable Google Speech Services, or use Text Chat.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            if (state.errorMessage != null) {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                ) {
                    Text(
                        text = state.errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stateCaption,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )

            VoiceOrb(
                state = state.orbState,
                size = 230.dp,
                onClick = {
                    if (state.orbState == VoiceOrbState.LISTENING) {
                        viewModel.stopListening()
                    } else if (!state.isProcessing) {
                        requestMicAndListen()
                    }
                }
            )

            // Controls
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.orbState == VoiceOrbState.LISTENING) {
                    Button(
                        onClick = viewModel::stopListening,
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Stop Listening")
                    }
                } else {
                    Button(
                        onClick = ::requestMicAndListen,
                        enabled = state.isSpeechAvailable && !state.isProcessing,
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Start Listening")
                    }
                }

                if (state.isSpeaking) {
                    OutlinedButton(
                        onClick = viewModel::stopSpeaking,
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Mute")
                    }
                } else {
                    OutlinedButton(
                        onClick = viewModel::replayLastResponse,
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Speak")
                    }
                }
            }

            // Recognized Speech Card
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "YOU SAID",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = state.recognizedText.ifBlank { "Waiting for voice input..." },
                    style = MaterialTheme.typography.bodyLarge
                )
            }

            // AI Response Card
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
            ) {
                Text(
                    text = "ZENITH RESPONSE",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = state.aiResponseText,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Start
                )
            }
        }
    }
}
