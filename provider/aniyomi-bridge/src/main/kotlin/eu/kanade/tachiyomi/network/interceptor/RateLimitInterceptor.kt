@file:JvmName("RateLimitInterceptorKt")

package eu.kanade.tachiyomi.network.interceptor

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

fun OkHttpClient.Builder.rateLimit(
    permits: Int,
    period: Long = 1,
    unit: TimeUnit = TimeUnit.SECONDS,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(permits, unit.toMillis(period)))

fun OkHttpClient.Builder.rateLimit(
    permits: Int,
    period: Duration = 1.seconds,
): OkHttpClient.Builder = addInterceptor(RateLimitInterceptor(permits, period.inWholeMilliseconds))

private class RateLimitInterceptor(
    private val permits: Int,
    private val periodMs: Long,
) : Interceptor {
    private val timestamps = ArrayDeque<Long>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val waitMs = synchronized(timestamps) {
            val now = System.currentTimeMillis()
            while (timestamps.isNotEmpty() && now - timestamps.first() >= periodMs) {
                timestamps.removeFirst()
            }
            if (timestamps.size < permits.coerceAtLeast(1)) {
                timestamps.addLast(now)
                0L
            } else {
                val nextAllowed = timestamps.first() + periodMs
                timestamps.addLast(nextAllowed)
                (nextAllowed - now).coerceAtLeast(0L)
            }
        }
        if (waitMs > 0L) {
            runCatching { Thread.sleep(waitMs) }
        }
        return chain.proceed(chain.request())
    }
}
