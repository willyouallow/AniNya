package com.aninya.core.datastore

import android.content.Context
import com.aninya.core.common.LocalProfile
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

/**
 * Безопасное хранилище OAuth-токенов (Shikimori, AniList, WebDAV) поверх Android Keystore AES-256-GCM.
 */
class SecureTokenStore internal constructor(
    context: Context,
    val profile: LocalProfile,
    private val secretKey: (create: Boolean) -> SecretKey?,
) {
    @Inject
    constructor(@ApplicationContext context: Context, profile: LocalProfile) :
        this(context, profile, ::loadSecretKey)

    private val prefs = context.getSharedPreferences(profile.scopedName(PREFS_NAME), Context.MODE_PRIVATE)

    private val devicePrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private fun storage(key: String) = if (key.startsWith("proxy_")) devicePrefs else prefs

    fun putSecret(key: String, value: String): Boolean = putSecrets(mapOf(key to value))

    /** Prepare the whole account before replacing any value. A failed encryption never erases a key. */
    fun putSecrets(values: Map<String, String?>): Boolean = synchronized(keyLock) {
        runCatching {
            if (values.isEmpty()) return@synchronized true
            val target = storage(values.keys.first())
            require(values.keys.all { storage(it) === target })
            val previous = values.keys.associateWith { target.getString(it, null) }
            val editor = target.edit()
            val encryptionKey by lazy { checkNotNull(secretKey(true)) }
            for ((key, value) in values) {
                if (value == null) {
                    editor.remove(key)
                    continue
                }
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, encryptionKey)
                val bytes = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
                editor.putString(key, Base64.encodeToString(bytes, Base64.NO_WRAP))
            }
            if (editor.commit()) true else {
                // SharedPreferences applies edits in memory before it reports a disk failure.
                val rollback = target.edit()
                previous.forEach { (key, old) -> rollback.putString(key, old) }
                rollback.commit()
                false
            }
        }.getOrDefault(false)
    }

    fun getSecret(key: String): String? = synchronized(keyLock) {
        runCatching {
            val payload = storage(key).getString(key, null) ?: return@runCatching null
            val bytes = Base64.decode(payload, Base64.NO_WRAP)
            if (bytes.size <= GCM_IV_LENGTH) return@runCatching null
            val iv = bytes.copyOfRange(0, GCM_IV_LENGTH)
            val ciphertext = bytes.copyOfRange(GCM_IV_LENGTH, bytes.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val decryptionKey = secretKey(false) ?: return@runCatching null
            cipher.init(Cipher.DECRYPT_MODE, decryptionKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private val keyLock = Any()
        private const val PREFS_NAME = "aninya_secure_tokens"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "aninya_master_aes_gcm_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128

        private fun loadSecretKey(create: Boolean): SecretKey? {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            if (!create) return null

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
            return keyGenerator.generateKey()
        }
    }
}
