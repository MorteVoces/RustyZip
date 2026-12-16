package com.rpr.rustyphonerar.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class VaultEntry(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val password: String,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Pure JVM-testable codec & list operations for [PasswordVault].
 * Uses a simple escaped line format so it runs cleanly in JVM unit tests without Android org.json stubs.
 */
object VaultCodec {
    private fun escape(s: String): String =
        s.replace("\\", "\\\\")
            .replace("\t", "\\t")
            .replace("\n", "\\n")
            .replace("\r", "\\r")

    private fun unescape(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    fun encode(entries: List<VaultEntry>): String =
        entries.joinToString("\n") { e ->
            "${escape(e.id)}\t${escape(e.label)}\t${escape(e.password)}\t${e.createdAt}"
        }

    fun decode(raw: String): List<VaultEntry> {
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val parts = line.split("\t")
            if (parts.size < 3) return@mapNotNull null
            VaultEntry(
                id = unescape(parts[0]),
                label = unescape(parts[1]),
                password = unescape(parts[2]),
                createdAt = parts.getOrNull(3)?.toLongOrNull() ?: 0L
            )
        }
    }

    fun upsert(existing: List<VaultEntry>, label: String, password: String): List<VaultEntry> {
        val cleanLabel = label.trim().ifEmpty { "Arsip" }
        val cleanPass = password
        if (cleanPass.isEmpty()) return existing
        val filtered = existing.filterNot {
            it.label.equals(cleanLabel, ignoreCase = true) && it.password == cleanPass
        }
        return listOf(VaultEntry(label = cleanLabel, password = cleanPass)) + filtered
    }

    fun removeById(existing: List<VaultEntry>, id: String): List<VaultEntry> =
        existing.filterNot { it.id == id }
}

/**
 * Hardware-backed Android Keystore AES-256-GCM encrypted Password Vault.
 */
object PasswordVault {
    private const val PREFS_NAME = "rpr_password_vault"
    private const val KEY_BLOB = "encrypted_entries_v1"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "rpr_vault_aes_gcm_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        return "$ivB64:$ctB64"
    }

    private fun decrypt(payload: String): String {
        val parts = payload.split(":")
        require(parts.size == 2) { "Invalid vault payload" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, Charsets.UTF_8)
    }

    fun listEntries(context: Context): List<VaultEntry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val blob = prefs.getString(KEY_BLOB, null) ?: return emptyList()
        return runCatching { VaultCodec.decode(decrypt(blob)) }.getOrDefault(emptyList())
    }

    fun saveEntry(context: Context, label: String, password: String): List<VaultEntry> {
        val updated = VaultCodec.upsert(listEntries(context), label, password)
        persist(context, updated)
        return updated
    }

    fun deleteEntry(context: Context, id: String): List<VaultEntry> {
        val updated = VaultCodec.removeById(listEntries(context), id)
        persist(context, updated)
        return updated
    }

    private fun persist(context: Context, entries: List<VaultEntry>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val encoded = VaultCodec.encode(entries)
        runCatching {
            prefs.edit().putString(KEY_BLOB, encrypt(encoded)).apply()
        }
    }
}

/**
 * Biometric authentication helper with graceful fallback when device has no biometrics enrolled.
 */
object BiometricAuthHelper {
    private const val ALLOWED_AUTH =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

    fun authenticateOrFallback(
        context: Context,
        title: String,
        subtitle: String,
        onAuthenticated: () -> Unit,
        onError: (String) -> Unit = {}
    ) {
        val activity = context as? FragmentActivity
        if (activity == null) {
            onAuthenticated()
            return
        }
        val manager = BiometricManager.from(activity)
        val canAuth = manager.canAuthenticate(ALLOWED_AUTH)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            // Graceful fallback when device has no biometric or lockscreen credential enrolled
            onAuthenticated()
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onAuthenticated()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        onError(errString.toString())
                    }
                }
            }
        )

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(ALLOWED_AUTH)
            .build()

        prompt.authenticate(info)
    }
}
