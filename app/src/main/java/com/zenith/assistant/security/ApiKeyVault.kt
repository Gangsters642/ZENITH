package com.zenith.assistant.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface ApiKeyStore {
    fun saveKey(profileId: String, apiKey: String)
    fun getKey(profileId: String): String?
    fun deleteKey(profileId: String)
    fun hasKey(profileId: String): Boolean
    fun getMaskedKey(profileId: String): String
}

/**
 * Encrypts per-profile API keys using an Android Keystore AES-256-GCM key and stores only
 * Base64(iv + ciphertext) in a private SharedPreferences file, completely separate from Room.
 */
class AndroidKeystoreApiKeyVault(context: Context) : ApiKeyStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun saveKey(profileId: String, apiKey: String) {
        val cleaned = apiKey.trim()
        if (cleaned.isEmpty()) return
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(cleaned.toByteArray(Charsets.UTF_8))

        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)

        val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
        prefs.edit().putString(keyFor(profileId), encoded).apply()
    }

    override fun getKey(profileId: String): String? {
        val encoded = prefs.getString(keyFor(profileId), null) ?: return null
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLen = combined[0].toInt() and 0xFF
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val encrypted = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrNull()
    }

    override fun deleteKey(profileId: String) {
        prefs.edit().remove(keyFor(profileId)).apply()
    }

    override fun hasKey(profileId: String): Boolean = prefs.contains(keyFor(profileId))

    override fun getMaskedKey(profileId: String): String {
        val key = getKey(profileId)?.trim().orEmpty()
        return maskSecret(key)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun keyFor(profileId: String): String = "enc_key_$profileId"

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "ZenithApiKeyVaultMasterKey"
        private const val PREFS_NAME = "zenith_encrypted_api_keys"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        fun maskSecret(secret: String): String {
            val trimmed = secret.trim()
            if (trimmed.isEmpty()) return "None"
            if (trimmed.length <= 6) return "••••••••"
            val prefix = trimmed.take(4)
            val suffix = trimmed.takeLast(4)
            return "$prefix••••••••$suffix"
        }
    }
}
