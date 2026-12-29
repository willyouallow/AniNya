package com.aninya.provider.aniyomi

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.model.Episode
import com.aninya.core.model.MediaTrack
import com.aninya.core.model.VideoStream
import com.aninya.core.model.VoiceoverOption
import com.aninya.provider.api.AnimeProvider
import com.aninya.provider.api.ProviderSearchHit
import com.aninya.provider.api.VoiceoverExtractor
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Headers
import java.util.concurrent.ConcurrentHashMap
import com.aninya.core.model.episodeKey
import com.aninya.core.model.episodeOrder

/**
 * Изолированный адаптер: превращает любой загруженный Aniyomi `AnimeCatalogueSource`
 * в безопасный `AnimeProvider` AniNya с таймаутами, перехватом ошибок, TTL-кешем и нормализацией студий озвучки.
 */
class AniyomiExtensionAdapter(
    private val pkg: String,
    internal val source: AnimeCatalogueSource,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AnimeProvider {

    override val id: String = "aniyomi:$pkg:${source.id}"
    override val displayName: String = source.name
    override val isBuiltIn: Boolean = false

    private data class CachedEpisodes(
        val episodes: List<Pair<Int, SEpisode>>,
        val cachedAtMs: Long,
    )

    private val cachedEpisodesByRemote = ConcurrentHashMap<String, CachedEpisodes>()

    private val httpSource: AnimeHttpSource? = source as? AnimeHttpSource
    private val baseUrl: String = httpSource?.baseUrl.orEmpty()

    private val usesHosterList: Boolean by lazy {
        if (httpSource == null) return@lazy true
        hasOverriddenMethod(source.javaClass, "hosterListParse", okhttp3.Response::class.java) ||
            hasOverriddenMethod(source.javaClass, "getHosterList", SEpisode::class.java, kotlin.coroutines.Continuation::class.java)
    }

    override suspend fun search(query: String): AppResult<List<ProviderSearchHit>> = safeCall(appText(TextRes.string.aninya_search_845)) {
        val page = source.getSearchAnime(1, query, source.getFilterList())
        page.animes.map { anime ->
            ProviderSearchHit(
                providerId = id,
                remoteIdOrUrl = anime.url,
                title = anime.title,
                year = extractYear(anime.title),
                posterUrl = normalizeUrl(anime.thumbnail_url),
            )
        }
    }

    override suspend fun getVoiceovers(remoteIdOrUrl: String): AppResult<List<VoiceoverOption>> = safeCall(appText(TextRes.string.aninya_dub_list)) {
        val indexed = fetchEpisodes(remoteIdOrUrl)
        val grouped = indexed.groupBy { (_, ep) ->
            val rawLabel = ep.scanlator?.takeIf { it.isNotBlank() } ?: source.name
            VoiceoverExtractor.normalizeStudio(rawLabel)
        }
        if (grouped.isEmpty()) {
            listOf(
                VoiceoverOption(
                    providerId = id,
                    studioName = source.name,
                    rawLabel = source.name,
                    isSubtitles = false,
                    episodesCount = 0,
                ),
            )
        } else {
            grouped.map { (studio, pairs) ->
                val rawSample = pairs.firstOrNull()?.second?.scanlator ?: studio
                VoiceoverOption(
                    providerId = id,
                    studioName = studio,
                    rawLabel = rawSample,
                    isSubtitles = VoiceoverExtractor.isSubtitles(rawSample),
                    episodesCount = pairs.map { it.first }.distinct().size,
                )
            }
        }
    }

    override suspend fun getEpisodes(
        animeId: String,
        remoteIdOrUrl: String,
        voiceover: String?,
    ): AppResult<List<Episode>> = safeCall(appText(TextRes.string.aninya_episode_list)) {
        val indexed = fetchEpisodes(remoteIdOrUrl)
        val filtered = if (!voiceover.isNullOrBlank()) {
            indexed.filter { (_, ep) ->
                val raw = ep.scanlator?.takeIf { it.isNotBlank() } ?: source.name
                VoiceoverExtractor.normalizeStudio(raw).equals(voiceover, ignoreCase = true)
            }
        } else {
            indexed
        }

        filtered
            .map { (epNum, ep) ->
                Episode(
                    animeId = animeId,
                    number = epNum,
                    title = ep.name.takeIf { it.isNotBlank() },
                    previewUrl = normalizeUrl(ep.preview_url),
                )
            }
            .distinctBy { it.number }
            .sortedBy { it.number.episodeOrder() }
    }

    @Suppress("DEPRECATION")
    override suspend fun getStreams(
        remoteIdOrUrl: String,
        episodeNumber: Int,
        voiceover: String?,
    ): AppResult<List<VideoStream>> = safeCall(appText(TextRes.string.aninya_video_streams)) {
        val indexed = fetchEpisodes(remoteIdOrUrl)
        val matchingEpisodes = indexed
            .filter { (epNum, _) -> epNum == episodeNumber }
            .map { it.second }

        val targetEpisode = matchingEpisodes.firstOrNull { ep ->
            voiceover.isNullOrBlank() ||
                VoiceoverExtractor.normalizeStudio(ep.scanlator?.takeIf { it.isNotBlank() } ?: source.name).equals(voiceover, ignoreCase = true)
        } ?: return@safeCall emptyList()

        // Избегаем лишних HTTP-запросов: сначала вызываем тот API (hosters vs videoList), который реально переопределён.
        val effectiveHosters: List<Hoster> = if (usesHosterList) {
            val hosters = extensionCall { source.getHosterList(targetEpisode) }.getOrDefault(emptyList())
            if (hosters.isNotEmpty()) {
                hosters
            } else {
                val direct = extensionCall { source.getVideoList(targetEpisode) }.getOrDefault(emptyList())
                if (direct.isNotEmpty()) with(Hoster) { direct.toHosterList() } else emptyList()
            }
        } else {
            val direct = extensionCall { source.getVideoList(targetEpisode) }.getOrDefault(emptyList())
            if (direct.isNotEmpty()) {
                with(Hoster) { direct.toHosterList() }
            } else {
                extensionCall { source.getHosterList(targetEpisode) }.getOrDefault(emptyList())
            }
        }

        val sourceHeaders = headersToCleanMap(httpSource?.headers)
        val rankedStreams = mutableListOf<Pair<Boolean, VideoStream>>()

        for (hoster in effectiveHosters) {
            val videos = extensionCall { source.getVideoList(hoster) }.getOrDefault(emptyList())
            for (video in videos) {
                var resolved = video
                val hs = httpSource
                if (hs != null && (!resolved.initialized || resolved.videoUrl.isBlank())) {
                    resolved = extensionCall { hs.resolveVideo(resolved) }.getOrNull() ?: resolved
                    if (resolved.videoUrl.isBlank() && resolved.url.isNotBlank()) {
                        val fetchedUrl = extensionCall { hs.getVideoUrl(resolved) }.getOrNull()
                        if (!fetchedUrl.isNullOrBlank()) {
                            resolved = resolved.copy(videoUrl = fetchedUrl, initialized = true)
                        }
                    }
                }
                val finalUrl = normalizeUrl(resolved.videoUrl) ?: continue
                val mergedHeaders = mergeHeadersCaseInsensitive(sourceHeaders, headersToCleanMap(resolved.headers))

                val detectedStudio = VoiceoverExtractor.normalizeStudio(
                    targetEpisode.scanlator?.takeIf { it.isNotBlank() } ?: source.name,
                )
                val quality = extractQuality(resolved.videoTitle, resolved.resolution)

                val stream = VideoStream(
                    url = finalUrl,
                    quality = quality,
                    providerId = id,
                    voiceover = detectedStudio,
                    headers = mergedHeaders,
                    audioTrackUrls = resolved.audioTracks.mapNotNull { t ->
                        normalizeUrl(t.url)?.let { u -> MediaTrack(url = u, label = t.lang, language = t.lang) }
                    },
                    subtitleTrackUrls = resolved.subtitleTracks.mapNotNull { t ->
                        normalizeUrl(t.url)?.let { u -> MediaTrack(url = u, label = t.lang, language = t.lang) }
                    },
                )
                rankedStreams += (resolved.preferred to stream)
            }
        }

        val voiceFiltered = if (!voiceover.isNullOrBlank()) {
            val exact = rankedStreams.filter { (_, s) ->
                s.voiceover.equals(voiceover, ignoreCase = true) ||
                    s.voiceover.contains(voiceover, ignoreCase = true)
            }
            exact.ifEmpty { rankedStreams }
        } else {
            rankedStreams
        }

        voiceFiltered
            .distinctBy { it.second.url }
            .sortedWith(
                compareByDescending<Pair<Boolean, VideoStream>> { it.first }
                    .thenByDescending { qualityRank(it.second.quality) },
            )
            .map { it.second }
    }

    private inline fun <T> extensionCall(block: () -> T): Result<T> =
        runCatching(block).onFailure { if (it is CancellationException) throw it }

    private suspend fun fetchEpisodes(remoteIdOrUrl: String): List<Pair<Int, SEpisode>> {
        val now = System.currentTimeMillis()
        cachedEpisodesByRemote[remoteIdOrUrl]?.let { entry ->
            if (now - entry.cachedAtMs <= EPISODE_CACHE_TTL_MS) {
                return entry.episodes
            }
            cachedEpisodesByRemote.remove(remoteIdOrUrl)
        }

        val sAnime = SAnime.create().apply { url = remoteIdOrUrl }
        val raw = extensionCall { source.getEpisodeList(sAnime) }.getOrDefault(emptyList())
        val seasons = if (raw.isEmpty() || sAnime.fetch_type == FetchType.Seasons) {
            extensionCall { source.getSeasonList(sAnime) }.getOrDefault(emptyList())
        } else emptyList()
        val eps = if (seasons.isEmpty()) {
            indexEpisodes(raw)
        } else {
            // Do not renumber later seasons when a preceding season fails to load.
            val ordered = if (seasons.all { it.season_number >= 0 }) seasons.sortedBy { it.season_number } else seasons
            val combined = mutableListOf<Pair<Int, SEpisode>>()
            var lastRegular = 0
            for (season in ordered) {
                val indexed = indexEpisodes(source.getEpisodeList(season))
                val first = indexed.firstOrNull { it.first > 0 }?.first
                val offset = if (first == null || first <= lastRegular) lastRegular else 0
                for ((number, episode) in indexed) {
                    val key = when {
                        number == 0 && lastRegular > 0 -> -lastRegular * 1000
                        number < 0 -> number - offset * 1000
                        else -> number + offset
                    }
                    combined += key to episode
                }
                lastRegular = maxOf(lastRegular, combined.maxOfOrNull { it.first } ?: 0)
            }
            combined.ifEmpty { indexEpisodes(raw) }
        }

        if (eps.isNotEmpty()) {
            if (cachedEpisodesByRemote.size >= MAX_CACHE_ENTRIES) {
                cachedEpisodesByRemote.clear()
            }
            cachedEpisodesByRemote[remoteIdOrUrl] = CachedEpisodes(eps, now)
        }
        return eps
    }

    /**
     * Единая детерминированная индексация серий для `getEpisodes` и `getStreams`:
     * гарантирует, что нумерация серий всегда совпадает между списком и загрузкой потоков.
     */
    private fun indexEpisodes(rawEpisodes: List<SEpisode>): List<Pair<Int, SEpisode>> {
        if (rawEpisodes.isEmpty()) return emptyList()
        val hasExplicitNumbers = rawEpisodes.any { it.episode_number >= 0f }
        // Многие сайты отдают серии в обратном порядке (от новой к первой): при отсутствии episode_number разворачиваем.
        val ordered = if (hasExplicitNumbers) {
            rawEpisodes.sortedBy { if (it.episode_number >= 0f) it.episode_number else Float.MAX_VALUE }
        } else {
            val firstNum = extractEpisodeNumberFromName(rawEpisodes.first().name)
            val lastNum = extractEpisodeNumberFromName(rawEpisodes.last().name)
            if (firstNum != null && lastNum != null && firstNum > lastNum) {
                rawEpisodes.asReversed()
            } else {
                rawEpisodes
            }
        }
        return ordered.mapIndexed { idx, ep ->
            extractEpisodeNumber(ep, idx + 1) to ep
        }
    }

    private fun normalizeUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            baseUrl.isNotBlank() -> "${baseUrl.trimEnd('/')}/${trimmed.trimStart('/')}"
            else -> trimmed
        }
    }

    private fun headersToCleanMap(headers: Headers?): Map<String, String> {
        if (headers == null || headers.size == 0) return emptyMap()
        val map = linkedMapOf<String, MutableList<String>>()
        val canonicalKey = linkedMapOf<String, String>()
        for (i in 0 until headers.size) {
            val name = headers.name(i)
            val value = headers.value(i)
            val lower = name.lowercase()
            canonicalKey.putIfAbsent(lower, name)
            map.getOrPut(lower) { mutableListOf() }.add(value)
        }
        return buildMap {
            for ((lower, values) in map) {
                val key = canonicalKey[lower] ?: lower
                val joined = if (lower == "cookie") values.joinToString("; ") else values.last()
                put(key, joined)
            }
        }
    }

    private fun mergeHeadersCaseInsensitive(
        base: Map<String, String>,
        override: Map<String, String>,
    ): Map<String, String> {
        val byLower = linkedMapOf<String, Pair<String, String>>()
        base.forEach { (k, v) -> byLower[k.lowercase()] = k to v }
        override.forEach { (k, v) -> byLower[k.lowercase()] = k to v }
        return byLower.values.toMap()
    }

    private fun hasOverriddenMethod(clazz: Class<*>, methodName: String, vararg params: Class<*>): Boolean {
        return runCatching {
            var current: Class<*>? = clazz
            while (current != null && current != AnimeHttpSource::class.java && current != Any::class.java) {
                val found = runCatching { current.getDeclaredMethod(methodName, *params) }.isSuccess
                if (found) return true
                current = current.superclass
            }
            false
        }.getOrDefault(false)
    }

    private suspend fun <T> safeCall(
        operation: String,
        block: suspend () -> T,
    ): AppResult<T> = withContext(ioDispatcher) {
        try {
            val result = withTimeout(TIMEOUT_MS) {
                block()
            }
            AppResult.Success(result)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            runCatching {
                android.util.Log.w("AniyomiAdapter", "Error during $operation in ${source.name} ($pkg)", err)
            }
            AppResult.Error(
                AppError.ProviderUnavailable(
                    providerId = id,
                    message = appText(TextRes.string.aninya_error_in_extension, operation, source.name, err.message ?: err.javaClass.simpleName),
                    cause = err,
                ),
            )
        }
    }

    companion object {
        private const val TIMEOUT_MS = 25_000L
        private const val EPISODE_CACHE_TTL_MS = 5 * 60_000L
        private const val MAX_CACHE_ENTRIES = 50

        private val FRACTIONAL_EP_REGEX = Regex(
            """(?:(?:серия|эпизод|episode|ep\.?|сер\.?|#)\s*|s\d+\s*e)(\d+[.,]\d{1,3})\b""",
            RegexOption.IGNORE_CASE,
        )
        private val EXPLICIT_EP_REGEX = Regex(
            """(?:(?:серия|эпизод|episode|ep\.?|сер\.?|#)\s*|s\d+\s*e)(\d+)""",
            RegexOption.IGNORE_CASE,
        )
        private val NOISE_STRIP_REGEX = Regex(
            """(\[?\b\d{3,4}p\b\]?|\b(?:сезон|season|s)\s*\d+\b|\b(?:19|20)\d{2}\b)""",
            RegexOption.IGNORE_CASE,
        )
        private val GENERIC_NUMBER_REGEX = Regex("""(\d+)""")
        private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")
        private val QUALITY_REGEX = Regex("""(\d{3,4})\s*p""", RegexOption.IGNORE_CASE)

        internal fun extractEpisodeNumberFromName(name: String): Int? {
            if (name.isBlank()) return null
            EXPLICIT_EP_REGEX.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            val cleaned = NOISE_STRIP_REGEX.replace(name, " ")
            return GENERIC_NUMBER_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }

        internal fun extractEpisodeNumber(ep: SEpisode, fallback: Int): Int {
            if (ep.episode_number >= 0f) return episodeKey(ep.episode_number.toDouble())
            FRACTIONAL_EP_REGEX.find(ep.name)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                ?.let { return episodeKey(it) }
            val fromName = extractEpisodeNumberFromName(ep.name)
            return (fromName ?: fallback).coerceAtLeast(0)
        }

        internal fun extractQuality(title: String, resolution: Int?): String {
            if (resolution != null && resolution > 0) return "${resolution}p"
            val match = QUALITY_REGEX.find(title)?.groupValues?.getOrNull(1)
            return if (match != null) "${match}p" else "Auto"
        }

        private fun qualityRank(quality: String): Int =
            quality.removeSuffix("p").toIntOrNull() ?: 500

        private fun extractYear(title: String): Int? =
            YEAR_REGEX.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }
}
