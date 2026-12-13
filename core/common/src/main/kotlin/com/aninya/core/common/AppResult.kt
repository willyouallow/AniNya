package com.aninya.core.common

/**
 * Единая типизированная обёртка результата операций во всех слоях AniNya.
 */
sealed interface AppResult<out T> {
    data class Success<T>(val data: T) : AppResult<T>
    data class Error(val error: AppError) : AppResult<Nothing>
}

sealed interface AppError {
    val message: String
    val cause: Throwable?

    data class Network(
        override val message: String,
        override val cause: Throwable? = null,
    ) : AppError

    data class BlockedOrMirrorRequired(
        val host: String,
        override val message: String = "Домен $host недоступен или заблокирован. Попробуйте сменить зеркало или включить DoH/прокси.",
        override val cause: Throwable? = null,
    ) : AppError

    data class CloudflareChallenge(
        val url: String,
        override val message: String = "Требуется прохождение проверки Cloudflare для $url",
        override val cause: Throwable? = null,
    ) : AppError

    data class Unauthorized(
        override val message: String = "Требуется авторизация",
        override val cause: Throwable? = null,
    ) : AppError

    data class Parsing(
        override val message: String,
        override val cause: Throwable? = null,
    ) : AppError

    data class ProviderUnavailable(
        val providerId: String,
        override val message: String,
        override val cause: Throwable? = null,
    ) : AppError

    data class Unknown(
        override val message: String,
        override val cause: Throwable? = null,
    ) : AppError
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Success -> AppResult.Success(transform(data))
    is AppResult.Error -> this
}

inline fun <T> runAppCatching(block: () -> T): AppResult<T> = try {
    AppResult.Success(block())
} catch (t: Throwable) {
    if (t is kotlinx.coroutines.CancellationException) throw t
    AppResult.Error(AppError.Unknown(t.message ?: "Неизвестная ошибка", t))
}
