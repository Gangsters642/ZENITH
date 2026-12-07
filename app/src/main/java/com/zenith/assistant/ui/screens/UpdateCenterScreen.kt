package com.zenith.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.ui.components.GlassCard
import com.zenith.assistant.update.UpdateStatus
import com.zenith.assistant.viewmodel.UpdateViewModel
import java.util.Locale

private val UpdateGreen = Color(0xFF1EE6A8)
private val UpdateAmber = Color(0xFFFFB74D)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateCenterScreen(
    viewModel: UpdateViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val primary = MaterialTheme.colorScheme.primary

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onInstallerReturned()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val statusColor = when (state.status) {
        UpdateStatus.UP_TO_DATE, UpdateStatus.DOWNLOAD_COMPLETE -> UpdateGreen
        UpdateStatus.UPDATE_AVAILABLE, UpdateStatus.CHECKING, UpdateStatus.DOWNLOADING, UpdateStatus.INSTALLING -> primary
        UpdateStatus.NO_INTERNET -> UpdateAmber
        UpdateStatus.FAILED -> MaterialTheme.colorScheme.error
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("ZENITH Update Center", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Settings • System • Updates",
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Version & Status Overview Card
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("UPDATE STATUS", style = MaterialTheme.typography.labelMedium, color = primary)
                    Text(
                        text = state.status.label.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = statusColor,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Installed: v${state.installedVersionName} (build ${state.installedVersionCode})",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = state.latestRelease?.let {
                        val codePart = it.versionCode?.let { c -> " (build $c)" } ?: ""
                        "Latest Release: v${it.versionName}$codePart"
                    } ?: "Latest Release: Not checked yet",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Source: github.com/${state.githubOwner}/${state.githubRepo}/releases",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = statusColor
                )

                Spacer(modifier = Modifier.height(14.dp))

                Button(
                    onClick = viewModel::checkForUpdates,
                    enabled = state.status != UpdateStatus.CHECKING && state.status != UpdateStatus.DOWNLOADING,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.status == UpdateStatus.CHECKING) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Checking...")
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Check for Updates")
                    }
                }
            }

            // Release Notes & Download / Install Card
            state.latestRelease?.let { release ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("RELEASE NOTES • ${release.tagName}", style = MaterialTheme.typography.labelMedium, color = primary)
                    if (release.publishedAt.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text("Published: ${release.publishedAt}", style = MaterialTheme.typography.labelMedium)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = release.releaseNotes, style = MaterialTheme.typography.bodyMedium)

                    Spacer(modifier = Modifier.height(14.dp))

                    if (state.status == UpdateStatus.DOWNLOADING) {
                        LinearProgressIndicator(
                            progress = { state.downloadProgress.fraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${formatBytes(state.downloadProgress.bytesDownloaded)} / ${formatBytes(state.downloadProgress.totalBytes)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = primary
                        )
                    }

                    if (state.verifiedSha256 != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = UpdateGreen, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (state.checksumVerified) "SHA-256 Verified: ${state.verifiedSha256?.take(16)}..."
                                else "SHA-256 Computed: ${state.verifiedSha256?.take(16)}...",
                                style = MaterialTheme.typography.labelMedium,
                                color = UpdateGreen
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    when (state.status) {
                        UpdateStatus.UPDATE_AVAILABLE, UpdateStatus.FAILED -> {
                            Button(
                                onClick = viewModel::downloadUpdate,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    if (state.status == UpdateStatus.FAILED) "Retry Download (${formatBytes(release.apkSizeBytes)})"
                                    else "Download Update (${formatBytes(release.apkSizeBytes)})"
                                )
                            }
                        }
                        UpdateStatus.DOWNLOAD_COMPLETE, UpdateStatus.INSTALLING -> {
                            Button(
                                onClick = {
                                    viewModel.prepareInstallIntent()?.let { intent ->
                                        context.startActivity(intent)
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.InstallMobile, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(if (state.needsInstallPermission) "Grant Install Permission" else "Install Update")
                            }
                        }
                        else -> Unit
                    }
                }
            }

            // Update Safety Note
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("UPDATE SAFETY & SIGNING", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "ZENITH only downloads APKs from official GitHub Releases, checks package ID, versionCode, SHA-256 checksum, and signing certificate compatibility, and uses Android's system Package Installer with your explicit confirmation.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "Unknown size"
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
