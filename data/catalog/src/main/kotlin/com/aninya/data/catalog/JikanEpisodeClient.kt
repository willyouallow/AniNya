package com.aninya.data.catalog

import com.aninya.core.common.IoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

data class JikanEpisodeMeta(
    val episodeNumber: Int,
    val title: String? = null,
    val isFiller: Boolean = false,
    val isRecap: Boolean = false,
)

@Serializable
private data class JikanEpisodesResponse(
    val pagination: JikanPaginationDto? = null,
    val data: List<JikanEpisodeDto> = emptyList(),
)

@Serializable
private data class JikanPaginationDto(
    @SerialName("has_next_page") val hasNextPage: Boolean = false,
    @SerialName("last_visible_page") val lastVisiblePage: Int = 1,
)

@Serializable
private data class JikanEpisodeDto(
    @SerialName("mal_id") val malId: Int = 0,
    val title: String? = null,
    val filler: Boolean = false,
    val recap: Boolean = false,
)

/**
 * Клиент бесплатного публичного Jikan v4 REST API (`https://api.jikan.moe/v4`)
 * для получения флагов филлеров (`filler`), рекапов (`recap`) и названий серий по MAL ID.
 * Поддерживает пагинацию до 5 страниц (до 500 серий), бережную обработку rate-limit (429)
 * и 30-минутный in-memory LRU кэш.
 */
@Singleton
class JikanEpisodeClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private data class CacheEntry(
        val expiresAtMs: Long,
        val episodes: Map<Int, JikanEpisodeMeta>,
    )

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<Long, CacheEntry>(CACHE_MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, CacheEntry>?): Boolean =
            size > CACHE_MAX_ENTRIES
    }

    suspend fun fetchEpisodes(malId: Long): Map<Int, JikanEpisodeMeta> = withContext(ioDispatcher) {
        if (malId <= 0L) return@withContext emptyMap()

        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            val cached = cache[malId]
            if (cached != null) {
                if (cached.expiresAtMs > now) {
                    return@withContext cached.episodes
                } else {
                    cache.remove(malId)
                }
            }
        }

        val collected = LinkedHashMap<Int, JikanEpisodeMeta>()
        var page = 1
        var hadSuccessfulPage = false

        while (page <= MAX_PAGES) {
            if (page > 1) {
                delay(PAGE_DELAY_MS)
            }
            val pageResult = fetchPageWithRetry(malId = malId, page = page) ?: break
            hadSuccessfulPage = true
            pageResult.data.forEach { dto ->
                if (dto.malId > 0) {
                    collected[dto.malId] = JikanEpisodeMeta(
                        episodeNumber = dto.malId,
                        title = dto.title?.trim()?.takeIf { it.isNotBlank() },
                        isFiller = dto.filler,
                        isRecap = dto.recap,
                    )
                }
            }
            if (pageResult.data.isEmpty() || pageResult.pagination?.hasNextPage != true) {
                break
            }
            page++
        }

        val immutable = collected.toMap()
        if (hadSuccessfulPage) {
            synchronized(cacheLock) {
                cache[malId] = CacheEntry(
                    expiresAtMs = System.currentTimeMillis() + CACHE_TTL_MS,
                    episodes = immutable,
                )
            }
        }
        immutable
    }

    private suspend fun fetchPageWithRetry(malId: Long, page: Int): JikanEpisodesResponse? {
        repeat(2) { attempt ->
            val request = Request.Builder()
                .url("$BASE_URL/anime/$malId/episodes?page=$page")
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            try {
                okHttpClient.newCall(request).execute().use { resp ->
                    when {
                        resp.isSuccessful -> {
                            val body = resp.body.string()
                            return runCatching {
                                json.decodeFromString<JikanEpisodesResponse>(body)
                            }.getOrNull()
                        }
                        resp.code == 429 && attempt == 0 -> {
                            delay(RATE_LIMIT_RETRY_DELAY_MS)
                        }
                        else -> return null
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    companion object {
        private const val BASE_URL = "https://api.jikan.moe/v4"
        private const val USER_AGENT = "AniNya/0.5"
        private const val MAX_PAGES = 5
        private const val PAGE_DELAY_MS = 380L
        private const val RATE_LIMIT_RETRY_DELAY_MS = 1_100L
        private const val CACHE_TTL_MS = 30L * 60L * 1_000L
        private const val CACHE_MAX_ENTRIES = 64
    }
}
