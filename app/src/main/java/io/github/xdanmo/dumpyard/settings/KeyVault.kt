package io.github.xdanmo.dumpyard.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the user's Gemini API key with an AndroidKeyStore AES-256-GCM key
 * and stores only IV + ciphertext in an excluded SharedPreferences file.
 */
class KeyVault(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    fun hasKey(): Boolean = hasEntry(KEY_IV, KEY_CIPHERTEXT)

    fun maskedTail(): String? = readKeyForRequest()?.let(::maskKeyTail)

    fun readKeyForRequest(): String? = readSecret(KEY_IV, KEY_CIPHERTEXT)

    fun saveKey(rawKey: String) {
        val trimmed = rawKey.trim()
        require(trimmed.isNotEmpty() && trimmed.all { it.code in 0x21..0x7E }) {
            "API key contains invalid characters."
        }
        saveSecret(trimmed, KEY_IV, KEY_CIPHERTEXT)
    }

    fun clearKey() = clearEntry(KEY_IV, KEY_CIPHERTEXT)

    fun hasCookies(): Boolean = hasEntry(COOKIES_IV, COOKIES_CIPHERTEXT)

    fun readCookiesForRequest(): String? = readSecret(COOKIES_IV, COOKIES_CIPHERTEXT)

    fun saveCookies(rawCookies: String) {
        val trimmed = rawCookies.trim()
        require(trimmed.isNotEmpty()) { "Cookies content cannot be empty." }
        saveSecret(trimmed, COOKIES_IV, COOKIES_CIPHERTEXT)
    }

    fun clearCookies() = clearEntry(COOKIES_IV, COOKIES_CIPHERTEXT)

    private fun hasEntry(ivKey: String, ctKey: String): Boolean = synchronized(lock) {
        !prefs.getString(ctKey, null).isNullOrBlank() &&
            !prefs.getString(ivKey, null).isNullOrBlank()
    }

    private fun readSecret(ivKey: String, ctKey: String): String? = synchronized(lock) {
        val ivB64 = prefs.getString(ivKey, null) ?: return null
        val ctB64 = prefs.getString(ctKey, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateSecretKey(),
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(ivB64, Base64.NO_WRAP)),
            )
            String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8)
                .trim()
                .takeIf { it.isNotEmpty() }
        }.onFailure {
            // Drop unreadable ciphertext (e.g. invalidated Keystore key) cleanly.
            clearEntry(ivKey, ctKey)
        }.getOrNull()
    }

    private fun saveSecret(secret: String, ivKey: String, ctKey: String) = synchronized(lock) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(
            cipher.doFinal(secret.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP,
        )
        prefs.edit()
            .putString(ivKey, ivB64)
            .putString(ctKey, ctB64)
            .commit()
    }

    private fun clearEntry(ivKey: String, ctKey: String) = synchronized(lock) {
        prefs.edit().remove(ivKey).remove(ctKey).commit()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    companion object {
        const val PREFS_NAME = "dumpyard_key_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "dumpyard_gemini_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_IV = "iv"
        private const val KEY_CIPHERTEXT = "ct"
        private const val COOKIES_IV = "cookies_iv"
        private const val COOKIES_CIPHERTEXT = "cookies_ct"
        private const val GCM_TAG_BITS = 128
    }
}

internal fun maskKeyTail(rawKey: String): String {
    val trimmed = rawKey.trim()
    if (trimmed.length <= 4) return "••••"
    return "••••••••••••${trimmed.takeLast(4)}"
}
