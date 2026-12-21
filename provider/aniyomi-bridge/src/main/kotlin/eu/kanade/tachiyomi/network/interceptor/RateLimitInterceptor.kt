@file:JvmName("RateLimitInterceptorKt")

package eu.kanade.tachiyomi.network.interceptor

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

fun OkHttpClient.Builder.rateLimit(
    permits: Int,
    period: Long = 1,
    unit: TimeUnit = TimeUnit.SECONDS,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(null, permits, unit.toNanos(period)))

fun OkHttpClient.Builder.rateLimit(
    permits: Int,
    period: Duration = 1.seconds,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(null, permits, period.inWholeNanoseconds))

fun OkHttpClient.Builder.rateLimit(
    permits: Int,
    period: java.time.Duration,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(null, permits, durationToNanos(period)))

fun OkHttpClient.Builder.rateLimitHost(
    url: HttpUrl,
    permits: Int,
    period: Long = 1,
    unit: TimeUnit = TimeUnit.SECONDS,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(url.host, permits, unit.toNanos(period)))

fun OkHttpClient.Builder.rateLimitHost(
    url: String,
    permits: Int,
    period: Long = 1,
    unit: TimeUnit = TimeUnit.SECONDS,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(extractHost(url), permits, unit.toNanos(period)))

fun OkHttpClient.Builder.rateLimitHost(
    url: HttpUrl,
    permits: Int,
    period: Duration = 1.seconds,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(url.host, permits, period.inWholeNanoseconds))

fun OkHttpClient.Builder.rateLimitHost(
    url: HttpUrl,
    permits: Int,
    period: java.time.Duration,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(url.host, permits, durationToNanos(period)))

fun OkHttpClient.Builder.rateLimitHost(
    url: String,
    permits: Int,
    period: Duration = 1.seconds,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(extractHost(url), permits, period.inWholeNanoseconds))

fun OkHttpClient.Builder.rateLimitHost(
    url: String,
    permits: Int,
    period: java.time.Duration,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(extractHost(url), permits, durationToNanos(period)))

private fun extractHost(url: String): String? =
    url.toHttpUrlOrNull()?.host ?: runCatching { java.net.URI(url).host }.getOrNull()

private fun durationToNanos(duration: java.time.Duration): Long =
    runCatching { duration.toNanos() }.getOrDefault(TimeUnit.SECONDS.toNanos(duration.seconds))

private class RateLimitInterceptor(
    private val host: String?,
    permits: Int,
    periodNanos: Long,
) : Interceptor {
    private val maxPermits = permits.coerceAtLeast(1)
    private val windowNanos = periodNanos.coerceAtLeast(1L)
    private val timestamps = ArrayDeque<Long>(maxPermits)

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (host != null && !req.url.host.equals(host, ignoreCase = true)) {
            return chain.proceed(req)
        }
        val waitNanos = synchronized(timestamps) {
            val now = System.nanoTime()
            while (timestamps.isNotEmpty() && now - timestamps.first() >= windowNanos) {
                timestamps.removeFirst()
            }
            if (timestamps.size < maxPermits) {
                timestamps.addLast(now)
                0L
            } else {
                // Удаляем самый старый слот и резервируем следующий доступный момент времени.
                val oldest = timestamps.removeFirst()
                val nextAllowed = maxOf(now, oldest + windowNanos)
                timestamps.addLast(nextAllowed)
                (nextAllowed - now).coerceAtLeast(0L)
            }
        }
        if (waitNanos > 0L) {
            try {
                TimeUnit.NANOSECONDS.sleep(waitNanos)
            } catch (ie: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Rate limit wait interrupted").apply { initCause(ie) }
            }
        }
        return chain.proceed(req)
    }
}
