package com.aninya.provider.aniyomi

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
import kotlin.math.roundToInt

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
        val episodes: List<SEpisode>,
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

    override suspend fun search(query: String): AppResult<List<ProviderSearchHit>> = safeCall("поиска") {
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

    override suspend fun getVoiceovers(remoteIdOrUrl: String): AppResult<List<VoiceoverOption>> = safeCall("списка озвучек") {
        val indexed = indexEpisodes(fetchRawEpisodes(remoteIdOrUrl))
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
    ): AppResult<List<Episode>> = safeCall("списка серий") {
        val indexed = indexEpisodes(fetchRawEpisodes(remoteIdOrUrl))
        val filtered = if (!voiceover.isNullOrBlank()) {
            val matching = indexed.filter { (_, ep) ->
                val raw = ep.scanlator?.takeIf { it.isNotBlank() } ?: source.name
                VoiceoverExtractor.normalizeStudio(raw).equals(voiceover, ignoreCase = true)
            }
            matching.ifEmpty { indexed }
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
            .sortedBy { it.number }
    }

    @Suppress("DEPRECATION")
    override suspend fun getStreams(
        remoteIdOrUrl: String,
        episodeNumber: Int,
        voiceover: String?,
    ): AppResult<List<VideoStream>> = safeCall("видеопотоков") {
        val indexed = indexEpisodes(fetchRawEpisodes(remoteIdOrUrl))
        val matchingEpisodes = indexed
            .filter { (epNum, _) -> epNum == episodeNumber }
            .map { it.second }

        val targetEpisode = matchingEpisodes.firstOrNull { ep ->
            voiceover.isNullOrBlank() ||
                VoiceoverExtractor.normalizeStudio(ep.scanlator ?: source.name).equals(voiceover, ignoreCase = true)
        } ?: matchingEpisodes.firstOrNull()
            ?: return@safeCall emptyList()

        // Избегаем лишних HTTP-запросов: сначала вызываем тот API (hosters vs videoList), который реально переопределён.
        val effectiveHosters: List<Hoster> = if (usesHosterList) {
            val hosters = runCatching { source.getHosterList(targetEpisode) }.getOrDefault(emptyList())
            if (hosters.isNotEmpty()) {
                hosters
            } else {
                val direct = runCatching { source.getVideoList(targetEpisode) }.getOrDefault(emptyList())
                if (direct.isNotEmpty()) with(Hoster) { direct.toHosterList() } else emptyList()
            }
        } else {
            val direct = runCatching { source.getVideoList(targetEpisode) }.getOrDefault(emptyList())
            if (direct.isNotEmpty()) {
                with(Hoster) { direct.toHosterList() }
            } else {
                runCatching { source.getHosterList(targetEpisode) }.getOrDefault(emptyList())
            }
        }

        val sourceHeaders = headersToCleanMap(httpSource?.headers)
        val rankedStreams = mutableListOf<Pair<Boolean, VideoStream>>()

        for (hoster in effectiveHosters) {
            val videos = runCatching { source.getVideoList(hoster) }.getOrDefault(emptyList())
            for (video in videos) {
                var resolved = video
                val hs = httpSource
                if (hs != null && (!resolved.initialized || resolved.videoUrl.isBlank())) {
                    resolved = runCatching { hs.resolveVideo(resolved) }.getOrNull() ?: resolved
                    if (resolved.videoUrl.isBlank() && resolved.url.isNotBlank()) {
                        val fetchedUrl = runCatching { hs.getVideoUrl(resolved) }.getOrNull()
                        if (!fetchedUrl.isNullOrBlank()) {
                            resolved = resolved.copy(videoUrl = fetchedUrl, initialized = true)
                        }
                    }
                }
                val finalUrl = normalizeUrl(resolved.videoUrl) ?: continue
                val mergedHeaders = mergeHeadersCaseInsensitive(sourceHeaders, headersToCleanMap(resolved.headers))

                val rawLabel = listOfNotNull(
                    hoster.hosterName.takeIf { it.isNotBlank() && it != Hoster.NO_HOSTER_LIST },
                    resolved.videoTitle.takeIf { it.isNotBlank() },
                    targetEpisode.scanlator?.takeIf { it.isNotBlank() },
                ).joinToString(" • ")

                val detectedStudio = VoiceoverExtractor.normalizeStudio(rawLabel.ifBlank { source.name })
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

    private suspend fun fetchRawEpisodes(remoteIdOrUrl: String): List<SEpisode> {
        val now = System.currentTimeMillis()
        cachedEpisodesByRemote[remoteIdOrUrl]?.let { entry ->
            if (now - entry.cachedAtMs <= EPISODE_CACHE_TTL_MS) {
                return entry.episodes
            }
            cachedEpisodesByRemote.remove(remoteIdOrUrl)
        }

        val sAnime = SAnime.create().apply { url = remoteIdOrUrl }
        var eps = runCatching { source.getEpisodeList(sAnime) }.getOrDefault(emptyList())
        // Поддержка v16 multi-season расширений (FetchType.Seasons / getSeasonList).
        if (eps.isEmpty() || sAnime.fetch_type == FetchType.Seasons) {
            val seasons = runCatching { source.getSeasonList(sAnime) }.getOrDefault(emptyList())
            if (seasons.isNotEmpty()) {
                val combined = mutableListOf<SEpisode>()
                for (season in seasons.take(6)) {
                    val seasonEps = runCatching { source.getEpisodeList(season) }.getOrDefault(emptyList())
                    combined += seasonEps
                }
                if (combined.isNotEmpty()) eps = combined
            }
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
            while (current != null && current != AnimeHttpSource::class.java && current != Object::class.java) {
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
                    message = "Ошибка $operation в расширении ${source.name}: ${err.message ?: err.javaClass.simpleName}",
                    cause = err,
                ),
            )
        }
    }

    companion object {
        private const val TIMEOUT_MS = 25_000L
        private const val EPISODE_CACHE_TTL_MS = 5 * 60_000L
        private const val MAX_CACHE_ENTRIES = 50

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
            if (ep.episode_number >= 0f) return ep.episode_number.roundToInt().coerceAtLeast(0)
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
