package io.github.xdanmo.dumpyard.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xdanmo.dumpyard.ai.GeminiKeyTester
import io.github.xdanmo.dumpyard.ai.KeyTestResult
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.ui.common.KeyTestStatus
import io.github.xdanmo.dumpyard.ui.common.toStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SetupUiState(
    val keyInput: String = "",
    val showInput: Boolean = false,
    val isTesting: Boolean = false,
    val verifiedKey: String? = null,
    val testStatus: KeyTestStatus? = null,
)

class SetupViewModel(
    private val preferences: AppPreferences,
    private val keyTester: GeminiKeyTester,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SetupUiState())
    val uiState: StateFlow<SetupUiState> = _uiState.asStateFlow()

    val currentModel: StateFlow<String> = preferences.modelName

    fun onKeyChanged(value: String) {
        val singleLine = value.filterNot { it == '\n' || it == '\r' }
        _uiState.update { state ->
            val trimmed = singleLine.trim()
            state.copy(
                keyInput = singleLine,
                verifiedKey = state.verifiedKey?.takeIf { it == trimmed },
                testStatus = if (state.verifiedKey == trimmed) state.testStatus else null,
            )
        }
    }

    fun toggleVisibility() {
        _uiState.update { it.copy(showInput = !it.showInput) }
    }

    fun onClipboardEmpty() {
        _uiState.update {
            it.copy(
                testStatus = KeyTestStatus(
                    isSuccess = false,
                    label = "Clipboard empty",
                    detail = "Copy your Gemini API key from AI Studio, then tap Paste.",
                ),
            )
        }
    }

    fun testKey() {
        val candidate = _uiState.value.keyInput.trim()
        if (_uiState.value.isTesting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true, testStatus = null) }
            val result = keyTester.testKey(candidate, preferences.modelName.value)
            _uiState.update {
                it.copy(
                    isTesting = false,
                    verifiedKey = if (result is KeyTestResult.Valid) candidate else null,
                    testStatus = result.toStatus(),
                )
            }
        }
    }

    fun saveAndContinue(onSuccess: () -> Unit) {
        val state = _uiState.value
        if (state.isTesting) return
        val candidate = state.keyInput.trim()
        if (state.verifiedKey == candidate && candidate.isNotEmpty()) {
            viewModelScope.launch {
                _uiState.update { it.copy(isTesting = true) }
                persistAndClear(candidate, onSuccess)
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true, testStatus = null) }
            val result = keyTester.testKey(candidate, preferences.modelName.value)
            if (result is KeyTestResult.Valid) {
                persistAndClear(candidate, onSuccess)
            } else {
                _uiState.update {
                    it.copy(
                        isTesting = false,
                        verifiedKey = null,
                        testStatus = result.toStatus(),
                    )
                }
            }
        }
    }

    private suspend fun persistAndClear(validKey: String, onSuccess: () -> Unit) {
        withContext(Dispatchers.IO) {
            preferences.saveApiKey(validKey)
        }
        // Clear plaintext input from Compose state immediately once stored in Keystore vault.
        _uiState.value = SetupUiState()
        onSuccess()
    }
}
