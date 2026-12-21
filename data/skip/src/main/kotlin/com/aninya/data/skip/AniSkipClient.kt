package com.aninya.data.skip

import com.aninya.core.common.IoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface AniSkipFetchResult {
    data class Found(val segments: List<SkipSegment>) : AniSkipFetchResult
    data object NotFound : AniSkipFetchResult
    data object Error : AniSkipFetchResult
}

interface AniSkipRemoteSource {
    suspend fun fetchSkipSegments(
        malId: Long,
        episodeNumber: Int,
        episodeLengthSec: Double = 0.0,
    ): List<SkipSegment>

    suspend fun fetchSkipResult(
        malId: Long,
        episodeNumber: Int,
        episodeLengthSec: Double = 0.0,
    ): AniSkipFetchResult {
        val segments = fetchSkipSegments(malId, episodeNumber, episodeLengthSec)
        return if (segments.isNotEmpty()) AniSkipFetchResult.Found(segments) else AniSkipFetchResult.Error
    }
}

@Serializable
private data class AniSkipResponseDto(
    val found: Boolean = false,
    val results: List<AniSkipResultDto> = emptyList(),
)

@Serializable
private data class AniSkipResultDto(
    val interval: AniSkipIntervalDto? = null,
    val skipType: String = "",
)

@Serializable
private data class AniSkipIntervalDto(
    val startTime: Double = 0.0,
    val endTime: Double = 0.0,
)

/**
 * Клиент AniSkip API v2 (https://api.aniskip.com) поверх единого OkHttpClient AniNya.
 */
@Singleton
class AniSkipClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : AniSkipRemoteSource {

    override suspend fun fetchSkipSegments(
        malId: Long,
        episodeNumber: Int,
        episodeLengthSec: Double,
    ): List<SkipSegment> = when (val res = fetchSkipResult(malId, episodeNumber, episodeLengthSec)) {
        is AniSkipFetchResult.Found -> res.segments
        AniSkipFetchResult.NotFound, AniSkipFetchResult.Error -> emptyList()
    }

    override suspend fun fetchSkipResult(
        malId: Long,
        episodeNumber: Int,
        episodeLengthSec: Double,
    ): AniSkipFetchResult = withContext(ioDispatcher) {
        if (malId <= 0L || episodeNumber <= 0) return@withContext AniSkipFetchResult.NotFound

        val url = buildString {
            append(BASE_URL)
            append("/skip-times/")
            append(malId)
            append('/')
            append(episodeNumber)
            append("?types=op&types=ed&types=recap&types=mixed-op&types=mixed-ed&episodeLength=")
            append(episodeLengthSec.coerceAtLeast(0.0).toInt())
        }

        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "AniNya-Android/0.5")
            .get()
            .build()

        try {
            okHttpClient.newCall(request).awaitResponse().use { response ->
                if (response.code == 404) return@use AniSkipFetchResult.NotFound
                if (!response.isSuccessful) return@use AniSkipFetchResult.Error
                val body = response.body.string()
                if (body.isBlank()) return@use AniSkipFetchResult.NotFound
                val parsed = json.decodeFromString<AniSkipResponseDto>(body)
                if (!parsed.found) return@use AniSkipFetchResult.NotFound

                val segments = parsed.results.mapNotNull { item ->
                    val interval = item.interval ?: return@mapNotNull null
                    val type = when (item.skipType.lowercase()) {
                        "op", "mixed-op" -> SkipSegmentType.OPENING
                        "ed", "mixed-ed" -> SkipSegmentType.ENDING
                        "recap" -> SkipSegmentType.RECAP
                        else -> null
                    } ?: return@mapNotNull null

                    SkipSegment(
                        type = type,
                        startSec = interval.startTime,
                        endSec = interval.endTime,
                        source = SkipSource.ANISKIP,
                    ).takeIf { it.isValid }
                }
                if (segments.isEmpty()) AniSkipFetchResult.NotFound else AniSkipFetchResult.Found(segments)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            AniSkipFetchResult.Error
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            },
        )
    }

    companion object {
        private const val BASE_URL = "https://api.aniskip.com/v2"
    }
}
