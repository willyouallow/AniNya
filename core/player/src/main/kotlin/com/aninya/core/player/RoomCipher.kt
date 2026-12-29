package com.aninya.core.player

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** v2 requires a random invitation. The relay sees an opaque topic and authenticated ciphertext. */
internal class RoomCipher(code: String) {
    private val secret = WatchTogetherClient.normalizeRoomCode(code).also {
        require(WatchTogetherClient.isValidRoomCode(it))
    }
    private fun derive(label: String) = MessageDigest.getInstance("SHA-256")
        .digest("aninya-sync-v2/$label/$secret".toByteArray())

    val topic = "aninya-sync-v2-" + encoder.encodeToString(derive("topic"))
    private val key = SecretKeySpec(derive("key"), "AES")
    private val accepted = linkedSetOf<String>()

    private fun cipher(mode: Int, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, nonce))
        updateAAD(topic.toByteArray())
    }

    fun seal(message: String): String {
        val nonce = ByteArray(12).also(random::nextBytes)
        val data = cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(message.toByteArray())
        return encoder.encodeToString(nonce + data)
    }

    @Synchronized
    fun open(payload: String): String? {
        if (payload.length !in 38..4096) return null
        return runCatching {
            val bytes = Base64.getUrlDecoder().decode(payload)
            val nonce = bytes.copyOf(12)
            val id = encoder.encodeToString(nonce)
            if (id in accepted) return null
            val data = cipher(Cipher.DECRYPT_MODE, nonce).doFinal(bytes, 12, bytes.size - 12)
            if (accepted.size >= 1024) accepted.remove(accepted.first())
            accepted.add(id)
            data.toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private companion object {
        val random = SecureRandom()
        val encoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    }
}
