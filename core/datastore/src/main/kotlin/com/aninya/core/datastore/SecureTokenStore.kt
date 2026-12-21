package com.aninya.core.datastore

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Безопасное хранилище OAuth-токенов (Shikimori, AniList, WebDAV) поверх Android Keystore AES-256-GCM.
 */
@Singleton
class SecureTokenStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val keyLock = Any()

    @Volatile
    private var cachedSecretKey: SecretKey? = null

    fun putSecret(key: String, value: String): Boolean {
        val firstAttempt = encryptAndSave(key, value)
        if (firstAttempt.isSuccess) return true
        val err = firstAttempt.exceptionOrNull()
        val isPermanentKeyFailure = err is android.security.keystore.KeyPermanentlyInvalidatedException ||
            err is java.security.UnrecoverableKeyException ||
            err?.cause is android.security.keystore.KeyPermanentlyInvalidatedException ||
            err?.cause is java.security.UnrecoverableKeyException
        if (!isPermanentKeyFailure) return false

        // Ротируем мастер-ключ и очищаем старые нерасшифровываемые записи только при необратимой инвалидации ключа.
        return runCatching {
            synchronized(keyLock) {
                cachedSecretKey = null
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (keyStore.containsAlias(KEY_ALIAS)) {
                    keyStore.deleteEntry(KEY_ALIAS)
                }
                prefs.edit().clear().commit()
            }
            encryptAndSave(key, value).isSuccess
        }.getOrDefault(false)
    }

    private fun encryptAndSave(key: String, value: String): Result<Unit> = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val payload = Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
        prefs.edit().putString(key, payload).apply()
    }

    fun getSecret(key: String): String? {
        val payload = prefs.getString(key, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(payload, Base64.NO_WRAP)
            if (bytes.size <= GCM_IV_LENGTH) return@runCatching null
            val iv = bytes.copyOfRange(0, GCM_IV_LENGTH)
            val ciphertext = bytes.copyOfRange(GCM_IV_LENGTH, bytes.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    fun removeSecret(key: String) {
        prefs.edit().remove(key).apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        cachedSecretKey?.let { return it }
        return synchronized(keyLock) {
            cachedSecretKey?.let { return@synchronized it }
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            val resolved = existing ?: run {
                val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGenerator.init(spec)
                keyGenerator.generateKey()
            }
            cachedSecretKey = resolved
            resolved
        }
    }

    companion object {
        private const val PREFS_NAME = "aninya_secure_tokens"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "aninya_master_aes_gcm_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
    }
}
