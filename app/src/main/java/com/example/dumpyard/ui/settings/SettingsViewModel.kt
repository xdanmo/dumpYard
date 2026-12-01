package com.example.dumpyard.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dumpyard.ai.GeminiKeyTester
import com.example.dumpyard.settings.AppPreferences
import com.example.dumpyard.ui.common.KeyTestStatus
import com.example.dumpyard.ui.common.toStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val modelInput: String = "",
    val modelSavedNotice: String? = null,
    val isTestingSavedKey: Boolean = false,
    val savedKeyStatus: KeyTestStatus? = null,
)

class SettingsViewModel(
    private val preferences: AppPreferences,
    private val keyTester: GeminiKeyTester,
) : ViewModel() {

    val maskedKey: StateFlow<String?> = preferences.maskedKeyTail
    val savedModelName: StateFlow<String> = preferences.modelName
    val wifiOnlyDownloads: StateFlow<Boolean> = preferences.wifiOnlyDownloads

    private val _uiState = MutableStateFlow(
        SettingsUiState(modelInput = preferences.modelName.value),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    fun setWifiOnlyDownloads(enabled: Boolean) {
        preferences.setWifiOnlyDownloads(enabled)
    }

    fun onModelInputChanged(value: String) {
        _uiState.update { it.copy(modelInput = value, modelSavedNotice = null) }
    }

    fun selectPresetModel(preset: String) {
        val saved = preferences.setModelName(preset)
        _uiState.update {
            it.copy(
                modelInput = saved,
                modelSavedNotice = "Model updated to $saved.",
                savedKeyStatus = null,
            )
        }
    }

    fun saveModelInput() {
        val saved = preferences.setModelName(_uiState.value.modelInput)
        _uiState.update {
            it.copy(
                modelInput = saved,
                modelSavedNotice = "Model updated to $saved.",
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
