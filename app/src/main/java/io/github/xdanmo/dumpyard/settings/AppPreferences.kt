package io.github.xdanmo.dumpyard.settings

import android.content.Context
import androidx.annotation.WorkerThread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Persists non-secret app preferences and exposes reactive key/model/downloader state. */
class AppPreferences(
    context: Context,
    private val keyVault: KeyVault,
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _modelName = MutableStateFlow(
        sanitizeModelName(prefs.getString(KEY_MODEL_NAME, DEFAULT_MODEL)),
    )
    val modelName: StateFlow<String> = _modelName.asStateFlow()

    private val _maskedKeyTail = MutableStateFlow(keyVault.maskedTail())
    val maskedKeyTail: StateFlow<String?> = _maskedKeyTail.asStateFlow()

    private val _hasKey = MutableStateFlow(keyVault.hasKey())
    val hasKey: StateFlow<Boolean> = _hasKey.asStateFlow()

    private val _wifiOnlyDownloads = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    val wifiOnlyDownloads: StateFlow<Boolean> = _wifiOnlyDownloads.asStateFlow()

    private val _batterySaverAware = MutableStateFlow(prefs.getBoolean(KEY_BATTERY_SAVER_AWARE, false))
    val batterySaverAware: StateFlow<Boolean> = _batterySaverAware.asStateFlow()

    private val _autoUpdateDownloader = MutableStateFlow(prefs.getBoolean(KEY_AUTO_UPDATE_DOWNLOADER, true))
    val autoUpdateDownloader: StateFlow<Boolean> = _autoUpdateDownloader.asStateFlow()

    private val _askContextLimit = MutableStateFlow(
        prefs.getInt(KEY_ASK_CONTEXT_LIMIT, DEFAULT_ASK_CONTEXT_LIMIT)
            .takeIf { it in ASK_CONTEXT_OPTIONS } ?: DEFAULT_ASK_CONTEXT_LIMIT,
    )
    val askContextLimit: StateFlow<Int> = _askContextLimit.asStateFlow()

    private val _hasCookies = MutableStateFlow(keyVault.hasCookies())
    val hasCookies: StateFlow<Boolean> = _hasCookies.asStateFlow()

    private val _ytdlpVersion = MutableStateFlow(prefs.getString(KEY_YTDLP_VERSION, null))
    val ytdlpVersion: StateFlow<String?> = _ytdlpVersion.asStateFlow()

    private val _lastYtdlpUpdateCheckMs = MutableStateFlow(prefs.getLong(KEY_YTDLP_LAST_CHECK_MS, 0L))
    val lastYtdlpUpdateCheckMs: StateFlow<Long> = _lastYtdlpUpdateCheckMs.asStateFlow()

    var consecutiveDownloadFailures: Int
        get() = prefs.getInt(KEY_CONSECUTIVE_FAILURES, 0)
        set(value) {
            prefs.edit().putInt(KEY_CONSECUTIVE_FAILURES, value.coerceAtLeast(0)).apply()
        }

    fun recordDownloaderStatus(version: String?, checkedAtMs: Long) {
        prefs.edit().apply {
            if (!version.isNullOrBlank()) putString(KEY_YTDLP_VERSION, version)
            putLong(KEY_YTDLP_LAST_CHECK_MS, checkedAtMs)
        }.apply()
        if (!version.isNullOrBlank()) _ytdlpVersion.value = version
        _lastYtdlpUpdateCheckMs.value = checkedAtMs
    }

    @WorkerThread
    fun saveCookies(rawCookies: String) {
        keyVault.saveCookies(rawCookies)
        _hasCookies.value = true
    }

    fun clearCookies() {
        keyVault.clearCookies()
        _hasCookies.value = false
    }

    @WorkerThread
    fun readCookiesForRequest(): String? {
        val secret = keyVault.readCookiesForRequest()
        if (secret == null && _hasCookies.value) {
            _hasCookies.value = keyVault.hasCookies()
        }
        return secret
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, enabled).apply()
        _wifiOnlyDownloads.value = enabled
    }

    fun setBatterySaverAware(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BATTERY_SAVER_AWARE, enabled).apply()
        _batterySaverAware.value = enabled
    }

    fun setAutoUpdateDownloader(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_UPDATE_DOWNLOADER, enabled).apply()
        _autoUpdateDownloader.value = enabled
    }

    fun setAskContextLimit(limit: Int) {
        val valid = if (limit in ASK_CONTEXT_OPTIONS) limit else DEFAULT_ASK_CONTEXT_LIMIT
        prefs.edit().putInt(KEY_ASK_CONTEXT_LIMIT, valid).apply()
        _askContextLimit.value = valid
    }

    @WorkerThread
    fun saveApiKey(rawKey: String) {
        keyVault.saveKey(rawKey)
        _hasKey.value = true
        _maskedKeyTail.value = keyVault.maskedTail()
    }

    fun clearApiKey() {
        keyVault.clearKey()
        _hasKey.value = false
        _maskedKeyTail.value = null
    }

    @WorkerThread
    fun readKeyForRequest(): String? {
        val secret = keyVault.readKeyForRequest()
        if (secret == null && (_hasKey.value || _maskedKeyTail.value != null)) {
            _hasKey.value = keyVault.hasKey()
            _maskedKeyTail.value = null
        }
        return secret
    }

    fun setModelName(rawModel: String): String {
        val normalized = sanitizeModelName(rawModel)
        prefs.edit().putString(KEY_MODEL_NAME, normalized).apply()
        _modelName.value = normalized
        return normalized
    }

    companion object {
        const val PREFS_NAME = "dumpyard_prefs"
        const val KEY_MODEL_NAME = "gemini_model_name"
        const val KEY_WIFI_ONLY = "wifi_only_downloads"
        const val KEY_BATTERY_SAVER_AWARE = "battery_saver_aware"
        const val KEY_AUTO_UPDATE_DOWNLOADER = "auto_update_downloader"
        const val KEY_ASK_CONTEXT_LIMIT = "ask_context_limit"
        const val DEFAULT_ASK_CONTEXT_LIMIT = 5
        val ASK_CONTEXT_OPTIONS = listOf(3, 5, 8, 12)
        private const val KEY_YTDLP_VERSION = "ytdlp_version"
        private const val KEY_YTDLP_LAST_CHECK_MS = "ytdlp_last_check_ms"
        private const val KEY_CONSECUTIVE_FAILURES = "consecutive_dl_failures"
        const val WEEKLY_UPDATE_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
        const val AUTO_UPDATE_FAILURE_THRESHOLD = 3
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        val MODEL_PRESETS = listOf(
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-flash-latest",
            "gemini-3.8-flash",
        )
    }
}

internal fun sanitizeModelName(rawModel: String?): String {
    val trimmed = rawModel.orEmpty().trim().removePrefix("models/")
    if (trimmed.isEmpty() || trimmed.any { it.code !in 0x21..0x7E }) {
        return AppPreferences.DEFAULT_MODEL
    }
    return trimmed
}
