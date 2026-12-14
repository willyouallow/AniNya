package eu.kanade.tachiyomi.network

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Сетевой мост для Aniyomi-расширений: пробрасывает единый OkHttpClient AniNya
 * со встроенным DNS-over-HTTPS, Split-Routing прокси, доменным CookieJar (синхронизированным с WebView)
 * и автоматическим прохождением JS-проверки Cloudflare.
 */
class NetworkHelper(
    val context: Context,
    okHttpClient: OkHttpClient = OkHttpClient(),
) {
    val cookieJar: CookieJar = DomainAwareCookieJar()

    private val cloudflareInterceptor = Interceptor { chain ->
        val request = chain.request()
        val response = chain.proceed(request)
        if (!isCloudflareChallenge(response)) {
            return@Interceptor response
        }
        val solved = solveCloudflareWithWebView(request.url, request.header("User-Agent") ?: DEFAULT_USER_AGENT)
        if (!solved) {
            return@Interceptor response
        }
        response.close()
        chain.proceed(request)
    }

    val client: OkHttpClient = okHttpClient.newBuilder()
        .cookieJar(cookieJar)
        .addInterceptor(cloudflareInterceptor)
        .build()

    @Deprecated("The regular client handles Cloudflare by default")
    val cloudflareClient: OkHttpClient = client

    fun defaultUserAgentProvider(): String = DEFAULT_USER_AGENT

    private fun isCloudflareChallenge(response: Response): Boolean {
        if (response.code != 403 && response.code != 503) return false
        val server = response.header("Server").orEmpty().lowercase()
        val mitigated = response.header("cf-mitigated").orEmpty().lowercase()
        return server.contains("cloudflare") || mitigated.contains("challenge")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun solveCloudflareWithWebView(url: HttpUrl, userAgent: String): Boolean {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull() ?: return false
        if (Looper.myLooper() == mainLooper) return false

        val latch = CountDownLatch(1)
        var resolved = false
        val handler = Handler(mainLooper)
        var webView: WebView? = null

        handler.post {
            runCatching {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                val wv = WebView(context.applicationContext)
                webView = wv
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                wv.settings.userAgentString = userAgent
                cm.setAcceptThirdPartyCookies(wv, true)
                wv.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        val rawCookies = runCatching { cm.getCookie(url.toString()) }.getOrNull().orEmpty()
                        if (rawCookies.contains("cf_clearance=")) {
                            syncRawCookieHeaderToJar(url, rawCookies)
                            resolved = true
                            latch.countDown()
                        }
                    }
                }
                wv.loadUrl(url.toString())
            }.onFailure {
                latch.countDown()
            }
        }

        runCatching { latch.await(14, TimeUnit.SECONDS) }

        handler.post {
            runCatching {
                val rawCookies = CookieManager.getInstance().getCookie(url.toString()).orEmpty()
                if (rawCookies.isNotBlank()) {
                    syncRawCookieHeaderToJar(url, rawCookies)
                    if (rawCookies.contains("cf_clearance=")) resolved = true
                }
                webView?.stopLoading()
                webView?.destroy()
                webView = null
            }
        }
        return resolved
    }

    private fun syncRawCookieHeaderToJar(url: HttpUrl, rawHeader: String) {
        val parsed = rawHeader.split(';')
            .map { it.trim() }
            .mapNotNull { pair -> Cookie.parse(url, pair) }
        if (parsed.isNotEmpty()) {
            cookieJar.saveFromResponse(url, parsed)
        }
    }

    private class DomainAwareCookieJar : CookieJar {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()
        private val webCookieManager: CookieManager? = runCatching { CookieManager.getInstance() }.getOrNull()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val now = System.currentTimeMillis()
            for (c in cookies) {
                val domainKey = c.domain.trimStart('.').lowercase()
                val list = store.getOrPut(domainKey) { mutableListOf() }
                synchronized(list) {
                    list.removeAll { it.name == c.name && it.domain.equals(c.domain, ignoreCase = true) && it.path == c.path }
                    if (c.expiresAt > now) {
                        list.add(c)
                    }
                }
                runCatching { webCookieManager?.setCookie(url.toString(), c.toString()) }
            }
            runCatching { webCookieManager?.flush() }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val host = url.host.lowercase()
            val result = linkedMapOf<String, Cookie>()

            // Подтягиваем куки из WebView CookieManager (переживают перезапуск приложения и CF-вызовы).
            runCatching { webCookieManager?.getCookie(url.toString()) }
                .getOrNull()
                ?.split(';')
                ?.map { it.trim() }
                ?.mapNotNull { Cookie.parse(url, it) }
                ?.forEach { c -> result["${c.name}|${c.domain}|${c.path}"] = c }

            for ((domainKey, list) in store) {
                if (host == domainKey || host.endsWith(".$domainKey")) {
                    synchronized(list) {
                        list.removeAll { it.expiresAt <= now }
                        list.forEach { c ->
                            if (c.matches(url)) {
                                result["${c.name}|${c.domain}|${c.path}"] = c
                            }
                        }
                    }
                }
            }
            return result.values.toList()
        }
    }

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
    }
}
