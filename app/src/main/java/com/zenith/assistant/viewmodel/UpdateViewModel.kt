package com.zenith.assistant.viewmodel

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.BuildConfig
import com.zenith.assistant.update.ApkDownloader
import com.zenith.assistant.update.ApkInstaller
import com.zenith.assistant.update.ApkVerifier
import com.zenith.assistant.update.DownloadProgress
import com.zenith.assistant.update.GitHubReleaseService
import com.zenith.assistant.update.ReleaseInfo
import com.zenith.assistant.update.UpdateServiceException
import com.zenith.assistant.update.UpdateStatus
import com.zenith.assistant.update.VersionComparator
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class UpdateCenterUiState(
    val installedVersionName: String = BuildConfig.VERSION_NAME,
    val installedVersionCode: Int = BuildConfig.VERSION_CODE,
    val githubOwner: String = BuildConfig.GITHUB_OWNER,
    val githubRepo: String = BuildConfig.GITHUB_REPO,
    val status: UpdateStatus = UpdateStatus.UP_TO_DATE,
    val latestRelease: ReleaseInfo? = null,
    val downloadProgress: DownloadProgress = DownloadProgress(0L, 0L),
    val downloadedApkFile: File? = null,
    val checksumVerified: Boolean = false,
    val verifiedSha256: String? = null,
    val needsInstallPermission: Boolean = false,
    val statusMessage: String = "Tap Check for Updates to query GitHub Releases."
)

class UpdateViewModel(
    private val appContext: Context,
    private val releaseService: GitHubReleaseService,
    private val apkDownloader: ApkDownloader,
    private val apkVerifier: ApkVerifier,
    private val apkInstaller: ApkInstaller
) : ViewModel() {

    private val _uiState = MutableStateFlow(UpdateCenterUiState())
    val uiState: StateFlow<UpdateCenterUiState> = _uiState.asStateFlow()

    private var downloadJob: Job? = null

    fun checkForUpdates() {
        if (!hasInternetConnection()) {
            _uiState.update {
                it.copy(
                    status = UpdateStatus.NO_INTERNET,
                    statusMessage = "No internet connection detected. Connect to the internet and retry."
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                status = UpdateStatus.CHECKING,
                statusMessage = "Checking GitHub Releases (${it.githubOwner}/${it.githubRepo})..."
            )
        }

        viewModelScope.launch {
            val current = _uiState.value
            val result = releaseService.fetchLatestStableRelease(current.githubOwner, current.githubRepo)
            result.fold(
                onSuccess = { release ->
                    val newer = VersionComparator.isNewerRelease(
                        installedVersionCode = current.installedVersionCode,
                        installedVersionName = current.installedVersionName,
                        remoteVersionCode = release.versionCode,
                        remoteVersionName = release.versionName
                    )
                    _uiState.update {
                        it.copy(
                            latestRelease = release,
                            status = if (newer) UpdateStatus.UPDATE_AVAILABLE else UpdateStatus.UP_TO_DATE,
                            downloadedApkFile = null,
                            checksumVerified = false,
                            verifiedSha256 = null,
                            statusMessage = if (newer) {
                                "Version ${release.versionName} is ready to download."
                            } else {
                                "ZENITH ${current.installedVersionName} (build ${current.installedVersionCode}) is up to date."
                            }
                        )
                    }
                },
                onFailure = { err ->
                    val mappedStatus = (err as? UpdateServiceException)?.status ?: UpdateStatus.FAILED
                    _uiState.update {
                        it.copy(
                            status = mappedStatus,
                            statusMessage = err.localizedMessage ?: "Failed to check for updates."
                        )
                    }
                }
            )
        }
    }

    fun downloadUpdate() {
        val release = _uiState.value.latestRelease ?: return
        if (!hasInternetConnection()) {
            _uiState.update {
                it.copy(
                    status = UpdateStatus.NO_INTERNET,
                    statusMessage = "No internet connection. Cannot download update."
                )
            }
            return
        }

        downloadJob?.cancel()
        _uiState.update {
            it.copy(
                status = UpdateStatus.DOWNLOADING,
                downloadProgress = DownloadProgress(0L, release.apkSizeBytes),
                downloadedApkFile = null,
                checksumVerified = false,
                statusMessage = "Downloading ${release.apkName}..."
            )
        }

        downloadJob = viewModelScope.launch {
            val downloadRes = apkDownloader.downloadApk(release) { progress ->
                _uiState.update { it.copy(downloadProgress = progress) }
            }

            downloadRes.fold(
                onSuccess = { file ->
                    _uiState.update { it.copy(statusMessage = "Verifying APK integrity and SHA-256...") }
                    val verification = apkVerifier.verifyDownloadedApk(
                        apkFile = file,
                        expectedSha256 = release.sha256Checksum,
                        installedVersionCode = _uiState.value.installedVersionCode
                    )
                    if (verification.isValid) {
                        _uiState.update {
                            it.copy(
                                status = UpdateStatus.DOWNLOAD_COMPLETE,
                                downloadedApkFile = file,
                                checksumVerified = verification.checksumVerified,
                                verifiedSha256 = verification.sha256Hex,
                                needsInstallPermission = !apkInstaller.canRequestPackageInstalls(),
                                statusMessage = if (verification.checksumVerified) {
                                    "Download complete & SHA-256 verified. Ready to install."
                                } else {
                                    "Download complete & package verified (no release SHA-256 published). Ready to install."
                                }
                            )
                        }
                    } else {
                        file.delete()
                        _uiState.update {
                            it.copy(
                                status = UpdateStatus.FAILED,
                                downloadedApkFile = null,
                                statusMessage = verification.errorMessage ?: "APK verification failed."
                            )
                        }
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            status = UpdateStatus.FAILED,
                            statusMessage = "Download failed: ${err.localizedMessage ?: "Unknown error"}"
                        )
                    }
                }
            )
        }
    }

    fun prepareInstallIntent(): Intent? {
        val file = _uiState.value.downloadedApkFile ?: return null
        if (!apkInstaller.canRequestPackageInstalls()) {
            _uiState.update {
                it.copy(
                    needsInstallPermission = true,
                    statusMessage = "Allow 'Install unknown apps' for ZENITH in Android Settings, then return and tap Install Update."
                )
            }
            return apkInstaller.buildInstallPermissionIntent()
        }
        _uiState.update {
            it.copy(
                needsInstallPermission = false,
                status = UpdateStatus.INSTALLING,
                statusMessage = "Opening Android Package Installer. Confirm the prompt to update ZENITH."
            )
        }
        return apkInstaller.buildInstallApkIntent(file)
    }

    fun onInstallerReturned() {
        val hasPerm = apkInstaller.canRequestPackageInstalls()
        _uiState.update {
            it.copy(
                needsInstallPermission = !hasPerm,
                status = if (it.downloadedApkFile != null) UpdateStatus.DOWNLOAD_COMPLETE else it.status,
                statusMessage = if (hasPerm && it.downloadedApkFile != null) {
                    "Permission granted. Tap Install Update to launch the Android installer."
                } else {
                    it.statusMessage
                }
            )
        }
    }

    private fun hasInternetConnection(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
