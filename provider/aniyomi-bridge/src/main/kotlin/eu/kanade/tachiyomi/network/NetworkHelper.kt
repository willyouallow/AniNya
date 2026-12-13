package eu.kanade.tachiyomi.network

import android.content.Context
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Сетевой мост для Aniyomi-расширений: пробрасывает единый OkHttpClient AniNya
 * со встроенным DNS-over-HTTPS, Split-Routing прокси и сохранением сессионных cookies.
 */
class NetworkHelper(
    @Suppress("unused") val context: Context,
    okHttpClient: OkHttpClient = OkHttpClient(),
) {
    private val cookieJar = object : CookieJar {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val host = url.host
            val list = store.getOrPut(host) { mutableListOf() }
            synchronized(list) {
                for (c in cookies) {
                    list.removeAll { it.name == c.name && it.path == c.path }
                    if (c.expiresAt > System.currentTimeMillis()) {
                        list.add(c)
                    }
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val host = url.host
            val result = mutableListOf<Cookie>()
            for ((storedHost, list) in store) {
                if (host == storedHost || host.endsWith(".$storedHost")) {
                    synchronized(list) {
                        list.removeAll { it.expiresAt <= now }
                        list.filterTo(result) { it.matches(url) }
                    }
                }
            }
            return result
        }
    }

    val client: OkHttpClient = okHttpClient.newBuilder()
        .cookieJar(cookieJar)
        .build()

    @Deprecated("The regular client handles Cloudflare by default")
    val cloudflareClient: OkHttpClient = client

    fun defaultUserAgentProvider(): String = DEFAULT_USER_AGENT

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
    }
}
