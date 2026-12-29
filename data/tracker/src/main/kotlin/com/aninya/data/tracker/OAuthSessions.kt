package com.aninya.data.tracker

import com.aninya.core.datastore.SecureTokenStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject

/** One outstanding browser login per tracker, including across Android process recreation. */
class OAuthSessions @Inject constructor(private val secrets: SecureTokenStore) {
    private val random = SecureRandom()

    class Client(val id: String, val secret: String)

    fun begin(tracker: String, clientId: String, clientSecret: String = ""): String? = synchronized(secrets.profile) {
        val nonce = ByteArray(32).also(random::nextBytes)
        val state = Base64.getUrlEncoder().withoutPadding().encodeToString(nonce)
        val saved = secrets.putSecrets(
            mapOf(
                "oauth_state_$tracker" to "${System.currentTimeMillis()}:$state",
                "oauth_client_$tracker" to clientId,
                "oauth_secret_$tracker" to clientSecret,
            ),
        )
        return state.takeIf { saved }
    }

    fun consume(tracker: String, state: String): Client? = synchronized(secrets.profile) {
        val record = secrets.getSecret("oauth_state_$tracker") ?: return null
        if (!matches(record, state, System.currentTimeMillis())) return null
        val id = secrets.getSecret("oauth_client_$tracker") ?: return null
        val secret = secrets.getSecret("oauth_secret_$tracker") ?: return null
        Client(id, secret).takeIf { cancel(tracker) }
    }

    fun cancel(tracker: String): Boolean = synchronized(secrets.profile) {
        secrets.putSecrets(cleared(tracker))
    }

    internal companion object {
        internal fun cleared(tracker: String): Map<String, String?> = mapOf(
            "oauth_state_$tracker" to null, "oauth_client_$tracker" to null, "oauth_secret_$tracker" to null,
        )

        internal fun matches(record: String, state: String, now: Long): Boolean {
            val issued = record.substringBefore(':').toLongOrNull() ?: return false
            if (state.length != 43 || now - issued !in 0L..600_000L) return false
            return MessageDigest.isEqual(record.substringAfter(':').toByteArray(), state.toByteArray())
        }
    }
}
