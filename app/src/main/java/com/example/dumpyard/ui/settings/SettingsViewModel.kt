package com.example.dumpyard.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dumpyard.ai.GeminiKeyTester
import com.example.dumpyard.ai.validateModelName
import com.example.dumpyard.downloader.DownloaderUpdateResult
import com.example.dumpyard.queue.ClipIntakeManager
import com.example.dumpyard.settings.AppPreferences
import com.example.dumpyard.ui.common.KeyTestStatus
import com.example.dumpyard.ui.common.toStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
)

class SettingsViewModel(
    private val preferences: AppPreferences,
    private val keyTester: GeminiKeyTester,
    private val intakeManager: ClipIntakeManager? = null,
) : ViewModel() {

    val maskedKey: StateFlow<String?> = preferences.maskedKeyTail
    val savedModelName: StateFlow<String> = preferences.modelName
    val wifiOnlyDownloads: StateFlow<Boolean> = preferences.wifiOnlyDownloads
    val ytdlpVersion: StateFlow<String?> = preferences.ytdlpVersion
    val lastYtdlpUpdateCheckMs: StateFlow<Long> = preferences.lastYtdlpUpdateCheckMs
    val hasCookies: StateFlow<Boolean> = preferences.hasCookies

    private val _uiState = MutableStateFlow(
        SettingsUiState(modelInput = preferences.modelName.value),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        // Clear any stale verification result after key replacement.
        viewModelScope.launch {
            preferences.maskedKeyTail.drop(1).collect {
                _uiState.update { it.copy(savedKeyStatus = null) }
            }
        }
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        preferences.setWifiOnlyDownloads(enabled)
    }

    fun refreshDownloaderVersion() {
        val manager = intakeManager ?: return
        viewModelScope.launch {
            manager.refreshDownloaderVersion()
        }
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
        preferences.saveCookies(trimmed)
        _uiState.update {
            it.copy(
                cookiesInput = "",
                cookiesNotice = "Cookies encrypted in Android Keystore.",
                cookiesIsError = false,
            )
        }
    }

    fun clearCookies() {
        preferences.clearCookies()
        _uiState.update {
            it.copy(
                cookiesInput = "",
                cookiesNotice = "Cookies cleared.",
                cookiesIsError = false,
            )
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
        val key = preferences.readKeyForRequest().orEmpty()
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingSavedKey = true, savedKeyStatus = null) }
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
