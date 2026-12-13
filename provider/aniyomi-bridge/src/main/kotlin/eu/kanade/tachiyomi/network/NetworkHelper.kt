package eu.kanade.tachiyomi.network

import android.content.Context
import okhttp3.OkHttpClient

/**
 * Сетевой мост для Aniyomi-расширений: пробрасывает единый OkHttpClient AniNya
 * со встроенным DNS-over-HTTPS и Split-Routing прокси.
 */
class NetworkHelper(
    @Suppress("unused") val context: Context,
    okHttpClient: OkHttpClient = OkHttpClient(),
) {
    val client: OkHttpClient = okHttpClient

    @Deprecated("The regular client handles Cloudflare by default")
    val cloudflareClient: OkHttpClient = okHttpClient

    fun defaultUserAgentProvider(): String = DEFAULT_USER_AGENT

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
    }
}
