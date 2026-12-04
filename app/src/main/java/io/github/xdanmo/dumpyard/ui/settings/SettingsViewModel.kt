package io.github.xdanmo.dumpyard.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xdanmo.dumpyard.BuildConfig
import io.github.xdanmo.dumpyard.ai.GeminiKeyTester
import io.github.xdanmo.dumpyard.ai.validateModelName
import io.github.xdanmo.dumpyard.backup.BackupManager
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.downloader.DownloaderUpdateResult
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.ui.common.KeyTestStatus
import io.github.xdanmo.dumpyard.ui.common.toStatus
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsUiState(
    val modelInput: String = "",
    val modelSavedNotice: String? = null,
    val modelError: String? = null,
    val isTestingSavedKey: Boolean = false,
    val savedKeyStatus: KeyTestStatus? = null,
    val isUpdatingDownloader: Boolean = false,
    val downloaderUpdateMessage: String? = null,
    val downloaderUpdateIsError: Boolean = false,
    val cookiesInput: String = "",
    val cookiesNotice: String? = null,
    val cookiesIsError: Boolean = false,
    val tagCounts: List<Pair<String, Int>> = emptyList(),
    val libraryMessage: String? = null,
    val libraryIsError: Boolean = false,
    val isBackupBusy: Boolean = false,
    val backupMessage: String? = null,
    val backupIsError: Boolean = false,
    val lastSnapshotPath: String? = null,
    val diagnosticsText: String = "",
)

class SettingsViewModel(
    private val preferences: AppPreferences,
    private val keyTester: GeminiKeyTester,
    private val intakeManager: ClipIntakeManager? = null,
    private val repository: ClipRepository? = null,
    private val backupManager: BackupManager? = null,
    private val workScheduler: WorkScheduler? = null,
) : ViewModel() {

    val maskedKey: StateFlow<String?> = preferences.maskedKeyTail
    val savedModelName: StateFlow<String> = preferences.modelName
    val wifiOnlyDownloads: StateFlow<Boolean> = preferences.wifiOnlyDownloads
    val batterySaverAware: StateFlow<Boolean> = preferences.batterySaverAware
    val autoUpdateDownloader: StateFlow<Boolean> = preferences.autoUpdateDownloader
    val askContextLimit: StateFlow<Int> = preferences.askContextLimit
    val ytdlpVersion: StateFlow<String?> = preferences.ytdlpVersion
    val lastYtdlpUpdateCheckMs: StateFlow<Long> = preferences.lastYtdlpUpdateCheckMs
    val hasCookies: StateFlow<Boolean> = preferences.hasCookies

    private val _uiState = MutableStateFlow(
        SettingsUiState(modelInput = preferences.modelName.value),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            preferences.maskedKeyTail.drop(1).collect {
                _uiState.update { it.copy(savedKeyStatus = null) }
            }
        }
        refreshTags()
        refreshDiagnostics()
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        preferences.setWifiOnlyDownloads(enabled)
    }

    fun setBatterySaverAware(enabled: Boolean) {
        preferences.setBatterySaverAware(enabled)
    }

    fun setAutoUpdateDownloader(enabled: Boolean) {
        preferences.setAutoUpdateDownloader(enabled)
    }

    fun setAskContextLimit(limit: Int) {
        preferences.setAskContextLimit(limit)
    }

    fun refreshTags() {
        val repo = repository ?: return
        viewModelScope.launch {
            val counts = repo.listAllTagCounts()
            _uiState.update { it.copy(tagCounts = counts) }
        }
    }

    fun renameOrMergeTag(sourceTag: String, targetRaw: String) {
        val repo = repository ?: return
        val cleanTarget = targetRaw.trim().lowercase().trimStart('#')
        if (cleanTarget.isEmpty()) {
            _uiState.update { it.copy(libraryMessage = "Enter a target tag name.", libraryIsError = true) }
            return
        }
        viewModelScope.launch {
            val updated = repo.mergeTagAcrossClips(sourceTag, cleanTarget)
            refreshTags()
            _uiState.update {
                it.copy(
                    libraryMessage = "Updated \"$sourceTag\" -> \"$cleanTarget\" across $updated clips.",
                    libraryIsError = false,
                )
            }
            if (updated > 0) {
                workScheduler?.enqueueEmbeddingBackfill()
            }
        }
    }

    fun deleteTag(tag: String) {
        val repo = repository ?: return
        viewModelScope.launch {
            val updated = repo.deleteTagAcrossClips(tag)
            refreshTags()
            _uiState.update {
                it.copy(
                    libraryMessage = "Removed tag \"$tag\" from $updated clips.",
                    libraryIsError = false,
                )
            }
            if (updated > 0) {
                workScheduler?.enqueueEmbeddingBackfill()
            }
        }
    }

    fun exportBackup(uri: Uri) {
        val manager = backupManager ?: return
        if (_uiState.value.isBackupBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBackupBusy = true, backupMessage = null, backupIsError = false) }
            runCatchingCancellable {
                manager.exportToUri(uri)
            }.onSuccess { res ->
                refreshDiagnostics()
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        backupMessage = "Exported ${res.clipCount} clips. Keys & cookies excluded.",
                        backupIsError = false,
                    )
                }
            }.onFailure { err ->
                AppDiagnostics.logError("BackupExport", err)
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        backupMessage = err.message ?: "Backup export failed.",
                        backupIsError = true,
                    )
                }
            }
        }
    }

    fun importBackup(uri: Uri) {
        val manager = backupManager ?: return
        if (_uiState.value.isBackupBusy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(isBackupBusy = true, backupMessage = null, backupIsError = false, lastSnapshotPath = null)
            }
            runCatchingCancellable {
                manager.importFromUri(uri)
            }.onSuccess { res ->
                refreshTags()
                refreshDiagnostics()
                val invalidNote = if (res.invalidSkippedCount > 0) {
                    ", ${res.invalidSkippedCount} rows skipped: invalid link"
                } else {
                    ""
                }
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        backupMessage = "Imported ${res.importedCount} clips (${res.skippedCount} duplicates$invalidNote).",
                        backupIsError = false,
                        lastSnapshotPath = res.snapshotPath,
                    )
                }
            }.onFailure { err ->
                AppDiagnostics.logError("BackupImport", err)
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        backupMessage = err.message ?: "Backup file could not be imported.",
                        backupIsError = true,
                        lastSnapshotPath = null,
                    )
                }
            }
        }
    }

    fun restoreLastSnapshot() {
        val manager = backupManager ?: return
        val path = _uiState.value.lastSnapshotPath ?: return
        if (_uiState.value.isBackupBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBackupBusy = true, lastSnapshotPath = null) }
            runCatchingCancellable {
                manager.restoreSnapshot(path)
            }.onSuccess { res ->
                refreshTags()
                refreshDiagnostics()
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        backupMessage = "Restored previous library (${res.importedCount} clips).",
                        backupIsError = false,
                    )
                }
            }.onFailure { err ->
                AppDiagnostics.logError("BackupRestore", err)
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        backupMessage = err.message ?: "Could not restore previous library.",
                        backupIsError = true,
                    )
                }
            }
        }
    }

    fun dismissSnapshotPrompt() {
        _uiState.update { it.copy(lastSnapshotPath = null) }
    }

    fun refreshDiagnostics() {
        viewModelScope.launch {
            val clips = repository?.listAllClips().orEmpty()
            val failed = clips.count { it.errorKind != null }
            val report = AppDiagnostics.formatReport(
                appVersion = BuildConfig.VERSION_NAME,
                modelName = preferences.modelName.value,
                ytdlpVersion = preferences.ytdlpVersion.value,
                clipCount = clips.size,
                failedCount = failed,
            )
            _uiState.update { it.copy(diagnosticsText = report) }
        }
    }

    fun clearDiagnostics() {
        AppDiagnostics.clear()
        refreshDiagnostics()
    }

    fun refreshDownloaderVersion() {
        val manager = intakeManager ?: return
        viewModelScope.launch { manager.refreshDownloaderVersion() }
    }

    fun updateDownloader() {
        val manager = intakeManager ?: return
        if (_uiState.value.isUpdatingDownloader) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUpdatingDownloader = true,
                    downloaderUpdateMessage = null,
                    downloaderUpdateIsError = false,
                )
            }
            when (val res = manager.updateDownloader()) {
                is DownloaderUpdateResult.Updated -> _uiState.update {
                    it.copy(
                        isUpdatingDownloader = false,
                        downloaderUpdateMessage = "Updated yt-dlp to ${res.version ?: "latest"}.",
                        downloaderUpdateIsError = false,
                    )
                }
                is DownloaderUpdateResult.AlreadyUpToDate -> _uiState.update {
                    it.copy(
                        isUpdatingDownloader = false,
                        downloaderUpdateMessage = "Already up to date (${res.version ?: "latest"}).",
                        downloaderUpdateIsError = false,
                    )
                }
                is DownloaderUpdateResult.Failed -> _uiState.update {
                    it.copy(
                        isUpdatingDownloader = false,
                        downloaderUpdateMessage = res.message,
                        downloaderUpdateIsError = true,
                    )
                }
            }
            refreshDiagnostics()
        }
    }

    fun onCookiesInputChanged(value: String) {
        _uiState.update {
            it.copy(
                cookiesInput = value,
                cookiesNotice = null,
                cookiesIsError = false,
            )
        }
    }

    fun saveCookiesInput() {
        val trimmed = _uiState.value.cookiesInput.trim()
        if (trimmed.isEmpty()) {
            _uiState.update {
                it.copy(
                    cookiesNotice = "Paste Netscape cookies.txt content from a secondary account first.",
                    cookiesIsError = true,
                )
            }
            return
        }
        viewModelScope.launch {
            runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    preferences.saveCookies(trimmed)
                }
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        cookiesInput = "",
                        cookiesNotice = "Instagram cookies encrypted in Android Keystore.",
                        cookiesIsError = false,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        cookiesNotice = err.message ?: "Invalid Netscape cookies.txt format.",
                        cookiesIsError = true,
                    )
                }
            }
        }
    }

    fun clearCookies() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                preferences.clearCookies()
            }
            _uiState.update {
                it.copy(
                    cookiesInput = "",
                    cookiesNotice = "Cookies cleared.",
                    cookiesIsError = false,
                )
            }
        }
    }

    fun onModelInputChanged(value: String) {
        _uiState.update {
            it.copy(
                modelInput = value.filterNot { ch -> ch == '\n' || ch == '\r' },
                modelSavedNotice = null,
                modelError = null,
            )
        }
    }

    fun resetModelDraft() {
        _uiState.update {
            it.copy(
                modelInput = preferences.modelName.value,
                modelSavedNotice = null,
                modelError = null,
            )
        }
    }

    fun selectPresetModel(preset: String) {
        val saved = preferences.setModelName(preset)
        _uiState.update {
            it.copy(
                modelInput = saved,
                modelSavedNotice = "Model updated to $saved.",
                modelError = null,
                savedKeyStatus = null,
            )
        }
    }

    fun saveModelInput() {
        val candidate = _uiState.value.modelInput
        validateModelName(candidate)?.let { reason ->
            _uiState.update { it.copy(modelSavedNotice = null, modelError = reason) }
            return
        }
        val saved = preferences.setModelName(candidate)
        _uiState.update {
            it.copy(
                modelInput = saved,
                modelSavedNotice = "Model updated to $saved.",
                modelError = null,
                savedKeyStatus = null,
            )
        }
    }

    fun testSavedKey() {
        if (_uiState.value.isTestingSavedKey) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingSavedKey = true, savedKeyStatus = null) }
            val key = withContext(Dispatchers.IO) { preferences.readKeyForRequest().orEmpty() }
            val result = keyTester.testKey(key, preferences.modelName.value)
            _uiState.update {
                it.copy(
                    isTestingSavedKey = false,
                    savedKeyStatus = result.toStatus(),
                )
            }
        }
    }
}
