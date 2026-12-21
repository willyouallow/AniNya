package eu.kanade.tachiyomi.network

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
    private val cfSolveMutex = Mutex()

    private val cloudflareInterceptor = Interceptor { chain ->
        val request = chain.request()
        val response = chain.proceed(request)
        if (!isCloudflareChallenge(response)) {
            return@Interceptor response
        }
        val previousClearance = getCurrentCfClearance(request.url)
        val userAgent = request.header("User-Agent") ?: DEFAULT_USER_AGENT
        val solved = runBlocking {
            cfSolveMutex.withLock {
                // Если параллельный запрос уже обновил cf_clearance пока мы ждали Mutex — повторный WebView не нужен.
                val latestClearance = getCurrentCfClearance(request.url)
                if (latestClearance != null && latestClearance != previousClearance) {
                    true
                } else {
                    solveCloudflareWithWebView(request.url, userAgent, previousClearance)
                }
            }
        }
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
        val mitigated = response.header("cf-mitigated").orEmpty().trim()
        if (mitigated.equals("challenge", ignoreCase = true)) {
            return true
        }
        val bodySnippet = runCatching { response.peekBody(CF_PEEK_BYTES).string() }.getOrNull().orEmpty()
        if (bodySnippet.isEmpty()) return false
        return bodySnippet.contains("Just a moment", ignoreCase = true) ||
            bodySnippet.contains("cf_chl_opt", ignoreCase = false) ||
            bodySnippet.contains("/cdn-cgi/challenge-platform", ignoreCase = false) ||
            bodySnippet.contains("_cf_chl_tk", ignoreCase = false)
    }

    private fun getCurrentCfClearance(url: HttpUrl): String? {
        val fromWebView = runCatching { CookieManager.getInstance().getCookie(url.toString()) }
            .getOrNull()
            ?.let(::extractCfClearance)
        if (fromWebView != null) return fromWebView
        return cookieJar.loadForRequest(url)
            .firstOrNull { it.name == CF_CLEARANCE_COOKIE }
            ?.value
            ?.takeIf { it.isNotBlank() }
    }

    private fun extractCfClearance(rawCookies: String): String? {
        if (rawCookies.isBlank()) return null
        return rawCookies.split(';')
            .asSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$CF_CLEARANCE_COOKIE=") }
            ?.substringAfter("$CF_CLEARANCE_COOKIE=")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun solveCloudflareWithWebView(
        url: HttpUrl,
        userAgent: String,
        previousClearance: String?,
    ): Boolean {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull() ?: return false
        if (Looper.myLooper() == mainLooper) return false

        val latch = CountDownLatch(1)
        val resolved = AtomicBoolean(false)
        val finished = AtomicBoolean(false)
        val handler = Handler(mainLooper)
        var webView: WebView? = null

        fun checkClearanceNow(cm: CookieManager): Boolean {
            val rawCookies = runCatching { cm.getCookie(url.toString()) }.getOrNull().orEmpty()
            val newClearance = extractCfClearance(rawCookies)
            if (newClearance != null && newClearance != previousClearance) {
                syncRawCookieHeaderToJar(url, rawCookies)
                if (resolved.compareAndSet(false, true)) {
                    latch.countDown()
                }
                return true
            }
            return false
        }

        val pollRunnable = object : Runnable {
            override fun run() {
                if (finished.get() || resolved.get()) return
                val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
                if (!checkClearanceNow(cm) && !finished.get()) {
                    handler.postDelayed(this, CF_POLL_INTERVAL_MS)
                }
            }
        }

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
                        if (!finished.get()) {
                            checkClearanceNow(cm)
                        }
                    }
                }
                wv.loadUrl(url.toString())
                handler.postDelayed(pollRunnable, CF_POLL_INTERVAL_MS)
            }.onFailure {
                latch.countDown()
            }
        }

        runCatching { latch.await(CF_TIMEOUT_SECONDS, TimeUnit.SECONDS) }

        val cleanupLatch = CountDownLatch(1)
        handler.post {
            try {
                finished.set(true)
                handler.removeCallbacks(pollRunnable)
                runCatching {
                    val cm = CookieManager.getInstance()
                    if (!resolved.get()) {
                        checkClearanceNow(cm)
                    }
                    cm.flush()
                }
                runCatching {
                    webView?.stopLoading()
                    webView?.destroy()
                    webView = null
                }
            } finally {
                cleanupLatch.countDown()
            }
        }
        runCatching { cleanupLatch.await(CF_CLEANUP_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
        return resolved.get()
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
                    list.removeAll {
                        it.name == c.name && it.domain.trimStart('.').lowercase() == domainKey
                    }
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
                ?.forEach { c -> result["$host|${c.name}"] = c }

            for ((domainKey, list) in store) {
                if (host == domainKey || host.endsWith(".$domainKey")) {
                    synchronized(list) {
                        list.removeAll { it.expiresAt <= now }
                        list.forEach { c ->
                            if (c.matches(url)) {
                                result["$host|${c.name}"] = c
                            }
                        }
                    }
                }
            }
            return result.values.toList()
        }
    }

    companion object {
        private const val CF_CLEARANCE_COOKIE = "cf_clearance"
        private const val CF_PEEK_BYTES = 64L * 1024L
        private const val CF_TIMEOUT_SECONDS = 14L
        private const val CF_CLEANUP_TIMEOUT_SECONDS = 2L
        private const val CF_POLL_INTERVAL_MS = 500L

        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
    }
}
