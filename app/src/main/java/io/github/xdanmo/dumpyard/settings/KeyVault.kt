package io.github.xdanmo.dumpyard.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.WorkerThread
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the user's Gemini API key and optional secondary cookies with an AndroidKeyStore AES-256-GCM key
 * and stores only IV + ciphertext (+ non-secret key tail) in a backup-excluded SharedPreferences file.
 */
class KeyVault internal constructor(
    context: Context,
    private val cipherFactory: () -> Cipher = { Cipher.getInstance(TRANSFORMATION) },
    private val existingKeyProvider: () -> SecretKey? = ::loadExistingKeyFromAndroidKeyStore,
    private val createKeyProvider: () -> SecretKey = ::getOrCreateSecretKeyInAndroidKeyStore,
) {
    constructor(context: Context) : this(
        context = context,
        cipherFactory = { Cipher.getInstance(TRANSFORMATION) },
        existingKeyProvider = ::loadExistingKeyFromAndroidKeyStore,
        createKeyProvider = ::getOrCreateSecretKeyInAndroidKeyStore,
    )

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    fun hasKey(): Boolean = hasEntry(KEY_IV, KEY_CIPHERTEXT)

    fun maskedTail(): String? = synchronized(lock) {
        if (!hasKey()) return@synchronized null
        // Never touch AndroidKeyStore on the main thread during cold start.
        prefs.getString(KEY_TAIL, null) ?: "••••"
    }

    @WorkerThread
    fun readKeyForRequest(): String? = readSecret(KEY_IV, KEY_CIPHERTEXT, KEY_TAIL)?.also { raw ->
        synchronized(lock) {
            if (prefs.getString(KEY_TAIL, null) == null) {
                prefs.edit().putString(KEY_TAIL, maskKeyTail(raw)).apply()
            }
        }
    }

    @WorkerThread
    fun saveKey(rawKey: String) {
        val trimmed = rawKey.trim()
        require(trimmed.isNotEmpty() && trimmed.all { it.code in 0x21..0x7E }) {
            "API key contains invalid characters."
        }
        saveSecret(trimmed, KEY_IV, KEY_CIPHERTEXT, tailKey = KEY_TAIL, tailValue = maskKeyTail(trimmed))
    }

    fun clearKey() = clearEntry(KEY_IV, KEY_CIPHERTEXT, KEY_TAIL)

    fun hasCookies(): Boolean = hasEntry(COOKIES_IV, COOKIES_CIPHERTEXT)

    @WorkerThread
    fun readCookiesForRequest(): String? = readSecret(COOKIES_IV, COOKIES_CIPHERTEXT)

    @WorkerThread
    fun saveCookies(rawCookies: String) {
        val filtered = parseAndFilterNetscapeCookies(rawCookies).getOrThrow()
        saveSecret(filtered, COOKIES_IV, COOKIES_CIPHERTEXT)
    }

    fun clearCookies() = clearEntry(COOKIES_IV, COOKIES_CIPHERTEXT)

    private fun hasEntry(ivKey: String, ctKey: String): Boolean = synchronized(lock) {
        !prefs.getString(ctKey, null).isNullOrBlank() &&
            !prefs.getString(ivKey, null).isNullOrBlank()
    }

    private fun readSecret(ivKey: String, ctKey: String, tailKey: String? = null): String? = synchronized(lock) {
        val ivB64 = prefs.getString(ivKey, null) ?: return null
        val ctB64 = prefs.getString(ctKey, null) ?: return null
        val secretKey = try {
            existingKeyProvider()
        } catch (t: Throwable) {
            AppDiagnostics.logError("KeyVaultLoad", t)
            return null
        }
        if (secretKey == null) {
            // Keystore alias no longer exists (e.g. restored prefs on a new device or cleared Keystore).
            clearEntry(ivKey, ctKey, tailKey)
            return null
        }

        return try {
            val cipher = cipherFactory()
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey,
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(ivB64, Base64.NO_WRAP)),
            )
            String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8)
                .trim()
                .takeIf { it.isNotEmpty() }
        } catch (e: KeyPermanentlyInvalidatedException) {
            AppDiagnostics.logError("KeyVaultPerm", e)
            clearEntry(ivKey, ctKey, tailKey)
            null
        } catch (e: UnrecoverableKeyException) {
            AppDiagnostics.logError("KeyVaultPerm", e)
            clearEntry(ivKey, ctKey, tailKey)
            null
        } catch (e: AEADBadTagException) {
            AppDiagnostics.logError("KeyVaultPerm", e)
            clearEntry(ivKey, ctKey, tailKey)
            null
        } catch (e: BadPaddingException) {
            AppDiagnostics.logError("KeyVaultPerm", e)
            clearEntry(ivKey, ctKey, tailKey)
            null
        } catch (e: IllegalArgumentException) {
            // Corrupt Base64 or IV bytes in SharedPreferences cannot recover.
            AppDiagnostics.logError("KeyVaultFormat", e)
            clearEntry(ivKey, ctKey, tailKey)
            null
        } catch (e: Throwable) {
            // Transient Keystore/binder/Provider/IO failures must NOT destroy the user's stored secret.
            AppDiagnostics.logError("KeyVaultTransient", e)
            null
        }
    }

    private fun saveSecret(
        secret: String,
        ivKey: String,
        ctKey: String,
        tailKey: String? = null,
        tailValue: String? = null,
    ) = synchronized(lock) {
        val cipher = cipherFactory()
        cipher.init(Cipher.ENCRYPT_MODE, createKeyProvider())
        val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(
            cipher.doFinal(secret.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP,
        )
        prefs.edit().apply {
            putString(ivKey, ivB64)
            putString(ctKey, ctB64)
            if (tailKey != null && tailValue != null) {
                putString(tailKey, tailValue)
            }
        }.commit()
    }

    private fun clearEntry(ivKey: String, ctKey: String, tailKey: String? = null) = synchronized(lock) {
        prefs.edit().apply {
            remove(ivKey)
            remove(ctKey)
            if (tailKey != null) remove(tailKey)
        }.commit()
    }

    companion object {
        const val PREFS_NAME = "dumpyard_key_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "dumpyard_gemini_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_IV = "iv"
        private const val KEY_CIPHERTEXT = "ct"
        private const val KEY_TAIL = "tail"
        private const val COOKIES_IV = "cookies_iv"
        private const val COOKIES_CIPHERTEXT = "cookies_ct"
        private const val GCM_TAG_BITS = 128

        private fun loadExistingKeyFromAndroidKeyStore(): SecretKey? {
            val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            return existing?.secretKey
        }

        private fun getOrCreateSecretKeyInAndroidKeyStore(): SecretKey {
            loadExistingKeyFromAndroidKeyStore()?.let { return it }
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
    }
}

internal fun maskKeyTail(rawKey: String): String {
    val trimmed = rawKey.trim()
    if (trimmed.length <= 4) return "••••"
    return "••••••••••••${trimmed.takeLast(4)}"
}

/**
 * Validates Netscape cookies.txt (7 tab-separated columns; optional #HttpOnly_ prefix)
 * and keeps only instagram.com entries so unrelated site cookies are never stored.
 */
fun parseAndFilterNetscapeCookies(raw: String): Result<String> {
    val lines = raw.lineSequence().map { it.trimEnd('\r') }.toList()
    val kept = mutableListOf<String>()

    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        val isHttpOnly = trimmed.startsWith("#HttpOnly_", ignoreCase = true)
        if (!isHttpOnly && trimmed.startsWith("#")) {
            continue
        }
        val payload = if (isHttpOnly) trimmed.substring("#HttpOnly_".length) else trimmed
        val fields = payload.split('\t')
        if (fields.size != 7) {
            return Result.failure(
                IllegalArgumentException("Invalid cookies.txt format: expected 7 tab-separated columns per Netscape line."),
            )
        }
        val domain = fields[0].trim().lowercase()
        val includeSubdomains = fields[1].trim().uppercase()
        val secure = fields[3].trim().uppercase()
        val name = fields[5].trim()
        if (domain.isEmpty() ||
            (includeSubdomains != "TRUE" && includeSubdomains != "FALSE") ||
            (secure != "TRUE" && secure != "FALSE") ||
            name.isEmpty()
        ) {
            return Result.failure(
                IllegalArgumentException("Invalid Netscape cookie row. Export directly from a browser cookies extension."),
            )
        }
        if (domain == "instagram.com" || domain.endsWith(".instagram.com")) {
            kept += trimmed
        }
    }

    if (kept.isEmpty()) {
        return Result.failure(
            IllegalArgumentException("No instagram.com cookies found. Paste Netscape cookies.txt for Instagram only."),
        )
    }

    val normalized = buildString {
        appendLine("# Netscape HTTP Cookie File")
        kept.forEach { appendLine(it) }
    }.trimEnd()
    return Result.success(normalized)
}
