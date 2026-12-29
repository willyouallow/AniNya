package com.aninya.provider.aniyomi

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.model.Episode
import com.aninya.core.model.MediaTrack
import com.aninya.core.model.VideoStream
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.model.episodeKey
import com.aninya.core.model.episodeOrder
import com.aninya.provider.api.AnimeProvider
import com.aninya.provider.api.ProviderSearchHit
import com.aninya.provider.api.VoiceoverExtractor
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Headers
import java.util.concurrent.ConcurrentHashMap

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

    private data class RawEpisodeEntry(
        val episode: SEpisode,
        val seasonIndex: Int? = null,
        val seasonTitle: String? = null,
    )

    private data class IndexedEpisode(
        val number: Int,
        val episode: SEpisode,
        val displayTitle: String?,
        val voiceover: String,
        val rawLabel: String,
    )

    private data class CachedEpisodes(
        val entries: List<RawEpisodeEntry>,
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
        val grouped = indexEpisodesByVoiceover(fetchRawEpisodes(remoteIdOrUrl))
        if (grouped.isEmpty()) {
            listOf(
                VoiceoverOption(
                    providerId = id,
                    studioName = VoiceoverExtractor.normalizeStudio(source.name),
                    rawLabel = source.name,
                    isSubtitles = false,
                    episodesCount = 0,
                    maxEpisodeNumber = 0,
                ),
            )
        } else {
            grouped.map { (studio, episodes) ->
                val rawSample = episodes.firstOrNull()?.rawLabel ?: studio
                VoiceoverOption(
                    providerId = id,
                    studioName = studio,
                    rawLabel = rawSample,
                    isSubtitles = VoiceoverExtractor.isSubtitles(rawSample),
                    episodesCount = episodes.size,
                    maxEpisodeNumber = episodes.maxOfOrNull { it.number }?.coerceAtLeast(0) ?: 0,
                )
            }
        }
    }

    override suspend fun getEpisodes(
        animeId: String,
        remoteIdOrUrl: String,
        voiceover: String?,
    ): AppResult<List<Episode>> = safeCall("списка серий") {
        val grouped = indexEpisodesByVoiceover(fetchRawEpisodes(remoteIdOrUrl))
        if (grouped.isEmpty()) return@safeCall emptyList()

        val selectedList = selectVoiceoverGroup(grouped, voiceover)
        selectedList
            .map { indexed ->
                Episode(
                    animeId = animeId,
                    number = indexed.number,
                    title = indexed.displayTitle,
                    previewUrl = normalizeUrl(indexed.episode.preview_url),
                    isFiller = indexed.episode.fillermark,
                )
            }
            .sortedBy { it.number.episodeOrder() }
    }

    @Suppress("DEPRECATION")
    override suspend fun getStreams(
        remoteIdOrUrl: String,
        episodeNumber: Int,
        voiceover: String?,
    ): AppResult<List<VideoStream>> = safeCall("видеопотоков") {
        val grouped = indexEpisodesByVoiceover(fetchRawEpisodes(remoteIdOrUrl))
        val selectedGroup = selectVoiceoverGroup(grouped, voiceover)
        val targetEntry = selectedGroup.firstOrNull { it.number == episodeNumber }
            ?: return@safeCall emptyList()
        val targetEpisode = targetEntry.episode

        var lastError: Throwable? = null

        suspend fun tryHosterList(): List<Hoster> = try {
            source.getHosterList(targetEpisode)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lastError = t
            emptyList()
        }

        suspend fun tryDirectVideoList(): List<Hoster> = try {
            val direct = source.getVideoList(targetEpisode)
            if (direct.isNotEmpty()) with(Hoster) { direct.toHosterList() } else emptyList()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lastError = t
            emptyList()
        }

        // Избегаем лишних HTTP-запросов: сначала вызываем тот API (hosters vs videoList), который реально переопределён.
        val effectiveHosters: List<Hoster> = if (usesHosterList) {
            tryHosterList().ifEmpty { tryDirectVideoList() }
        } else {
            tryDirectVideoList().ifEmpty { tryHosterList() }
        }

        if (effectiveHosters.isEmpty()) {
            lastError?.let { throw it }
        }

        val namedHostersCount = effectiveHosters
            .mapNotNull { it.hosterName.takeIf { name -> name.isNotBlank() && name != Hoster.NO_HOSTER_LIST } }
            .distinct()
            .size

        val sourceHeaders = headersToCleanMap(httpSource?.headers)
        val rankedStreams = mutableListOf<Pair<Boolean, VideoStream>>()

        for (hoster in effectiveHosters) {
            val videos = try {
                source.getVideoList(hoster)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastError = t
                emptyList()
            }
            val hosterLabel = hoster.hosterName.takeIf { it.isNotBlank() && it != Hoster.NO_HOSTER_LIST }

            for (video in videos) {
                var resolved = video
                val hs = httpSource
                if (hs != null && (!resolved.initialized || resolved.videoUrl.isBlank())) {
                    resolved = try {
                        hs.resolveVideo(resolved) ?: resolved
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        lastError = t
                        resolved
                    }
                    if (resolved.videoUrl.isBlank() && resolved.url.isNotBlank()) {
                        val fetchedUrl = try {
                            hs.getVideoUrl(resolved)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            lastError = t
                            null
                        }
                        if (!fetchedUrl.isNullOrBlank()) {
                            resolved = resolved.copy(videoUrl = fetchedUrl, initialized = true)
                        }
                    }
                }
                val finalUrl = normalizeUrl(resolved.videoUrl) ?: continue
                val mergedHeaders = mergeHeadersCaseInsensitive(sourceHeaders, headersToCleanMap(resolved.headers))

                val cleanVoiceover = resolveCleanVoiceover(
                    targetEpisode = targetEpisode,
                    hoster = hoster,
                    video = resolved,
                    requestedVoiceover = voiceover,
                )
                val baseQuality = extractQuality(resolved.videoTitle, resolved.resolution)
                val qualityLabel = if (namedHostersCount > 1 && hosterLabel != null) {
                    "$baseQuality • $hosterLabel"
                } else {
                    baseQuality
                }
                val mpvArgsMap = resolved.mpvArgs
                    .filter { (key, _) -> key.isNotBlank() }
                    .associate { (key, value) -> key to value }

                val stream = VideoStream(
                    url = finalUrl,
                    quality = qualityLabel,
                    providerId = id,
                    voiceover = cleanVoiceover,
                    headers = mergedHeaders,
                    audioTrackUrls = resolved.audioTracks.mapNotNull { t ->
                        normalizeUrl(t.url)?.let { u -> MediaTrack(url = u, label = t.lang, language = t.lang) }
                    },
                    subtitleTrackUrls = resolved.subtitleTracks.mapNotNull { t ->
                        normalizeUrl(t.url)?.let { u -> MediaTrack(url = u, label = t.lang, language = t.lang) }
                    },
                    mpvArgs = mpvArgsMap,
                )
                rankedStreams += (resolved.preferred to stream)
            }
        }

        if (rankedStreams.isEmpty()) {
            lastError?.let { throw it }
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

    private fun resolveCleanVoiceover(
        targetEpisode: SEpisode,
        hoster: Hoster,
        video: Video,
        requestedVoiceover: String?,
    ): String {
        targetEpisode.scanlator?.takeIf { it.isNotBlank() }?.let { scanlator ->
            return VoiceoverExtractor.normalizeStudio(scanlator)
        }
        val videoTitle = video.videoTitle.trim()
        if (videoTitle.isNotEmpty()) {
            val normalizedFromTitle = VoiceoverExtractor.normalizeStudio(videoTitle)
            if (!normalizedFromTitle.equals(videoTitle, ignoreCase = true)) {
                return normalizedFromTitle
            }
        }
        val hosterName = hoster.hosterName.takeIf { it.isNotBlank() && it != Hoster.NO_HOSTER_LIST }.orEmpty()
        if (hosterName.isNotEmpty()) {
            val normalizedFromHoster = VoiceoverExtractor.normalizeStudio(hosterName)
            if (!normalizedFromHoster.equals(hosterName, ignoreCase = true)) {
                return normalizedFromHoster
            }
        }
        requestedVoiceover?.takeIf { it.isNotBlank() }?.let {
            return VoiceoverExtractor.normalizeStudio(it)
        }
        return VoiceoverExtractor.normalizeStudio(source.name)
    }

    private suspend fun fetchRawEpisodes(remoteIdOrUrl: String): List<RawEpisodeEntry> {
        val now = System.currentTimeMillis()
        cachedEpisodesByRemote[remoteIdOrUrl]?.let { entry ->
            if (now - entry.cachedAtMs <= EPISODE_CACHE_TTL_MS) {
                return entry.entries
            }
            cachedEpisodesByRemote.remove(remoteIdOrUrl)
        }

        val sAnime = SAnime.create().apply { url = remoteIdOrUrl }
        // Безопасно запрашиваем детали аниме: v16-расширения часто задают fetch_type/memo именно в getAnimeDetails.
        try {
            val details = source.getAnimeDetails(sAnime)
            if (details !== sAnime) {
                sAnime.copyFrom(details)
                if (details.title.isNotBlank()) sAnime.title = details.title
                if (details.url.isNotBlank()) sAnime.url = details.url
            }
            if (sAnime.url.isBlank()) sAnime.url = remoteIdOrUrl
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Игнорируем ошибку метаданных, если расширение умеет отдавать серии напрямую по URL.
        }

        var firstError: Throwable? = null
        var entries: List<RawEpisodeEntry> = emptyList()

        suspend fun fetchFromSeasons(): List<RawEpisodeEntry> {
            val seasons = try {
                source.getSeasonList(sAnime)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: UnsupportedOperationException) {
                // Расширение не реализует сезонный API (обычное поведение для плоских источников).
                emptyList()
            } catch (_: NotImplementedError) {
                emptyList()
            } catch (t: Throwable) {
                if (firstError == null) firstError = t
                emptyList()
            }
            if (seasons.isEmpty()) return emptyList()

            val orderedSeasons = orderSeasonsChronologically(seasons).take(MAX_SEASONS)
            val combined = mutableListOf<RawEpisodeEntry>()
            orderedSeasons.forEachIndexed { idx, season ->
                // A failed season must not shift later episodes onto saved history or downloads.
                val seasonEps = source.getEpisodeList(season)
                val seasonNumber = idx + 1
                seasonEps.forEach { ep ->
                    combined += RawEpisodeEntry(
                        episode = ep,
                        seasonIndex = seasonNumber,
                        seasonTitle = season.title.takeIf { it.isNotBlank() },
                    )
                }
            }
            return combined
        }

        if (sAnime.fetch_type == FetchType.Seasons) {
            entries = fetchFromSeasons()
        }

        if (entries.isEmpty()) {
            val directEps = try {
                source.getEpisodeList(sAnime)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (firstError == null) firstError = t
                emptyList()
            }
            if (directEps.isNotEmpty()) {
                entries = directEps.map { RawEpisodeEntry(episode = it) }
            } else if (sAnime.fetch_type != FetchType.Seasons) {
                entries = fetchFromSeasons()
            }
        }

        if (entries.isEmpty()) {
            firstError?.let { throw it }
        }

        if (entries.isNotEmpty()) {
            if (cachedEpisodesByRemote.size >= MAX_CACHE_ENTRIES) {
                cachedEpisodesByRemote.clear()
            }
            cachedEpisodesByRemote[remoteIdOrUrl] = CachedEpisodes(entries, now)
        }
        return entries
    }

    private fun orderSeasonsChronologically(seasons: List<SAnime>): List<SAnime> {
        if (seasons.size <= 1) return seasons
        val hasExplicitNumbers = seasons.any { it.season_number > 0.0 }
        if (hasExplicitNumbers) {
            return seasons.sortedBy { if (it.season_number > 0.0) it.season_number else Double.MAX_VALUE }
        }
        val firstNum = extractSeasonNumberFromTitle(seasons.first().title)
        val lastNum = extractSeasonNumberFromTitle(seasons.last().title)
        return if (firstNum != null && lastNum != null && firstNum > lastNum) {
            seasons.asReversed()
        } else {
            seasons
        }
    }

    private fun selectVoiceoverGroup(
        grouped: Map<String, List<IndexedEpisode>>,
        voiceover: String?,
    ): List<IndexedEpisode> {
        if (grouped.isEmpty()) return emptyList()
        if (!voiceover.isNullOrBlank()) {
            val normalizedTarget = VoiceoverExtractor.normalizeStudio(voiceover)
            grouped.entries.firstOrNull { (studio, _) ->
                studio.equals(voiceover, ignoreCase = true) ||
                    studio.equals(normalizedTarget, ignoreCase = true)
            }?.let { return it.value }
            return emptyList()
        }
        return grouped.values.maxByOrNull { it.size }.orEmpty()
    }

    /**
     * Единая детерминированная индексация серий по группам озвучек для `getVoiceovers`, `getEpisodes` и `getStreams`:
     * - Сохраняет многосезонные серии (когда сезон 2+ перезапускает нумерацию с 1) вместо отбрасывания их через distinctBy.
     * - Гарантирует строго уникальные монотонные номера серий внутри каждой озвучки и префикс `[S2]` для последующих сезонов.
     */
    private fun indexEpisodesByVoiceover(rawEntries: List<RawEpisodeEntry>): Map<String, List<IndexedEpisode>> {
        if (rawEntries.isEmpty()) return emptyMap()
        val byVoiceover = linkedMapOf<String, MutableList<RawEpisodeEntry>>()
        for (entry in rawEntries) {
            val rawLabel = entry.episode.scanlator?.takeIf { it.isNotBlank() } ?: source.name
            val studio = VoiceoverExtractor.normalizeStudio(rawLabel)
            byVoiceover.getOrPut(studio) { mutableListOf() }.add(entry)
        }
        return byVoiceover.mapValues { (studio, groupEntries) ->
            indexSingleVoiceoverGroup(studio, groupEntries)
        }
    }

    private fun indexSingleVoiceoverGroup(
        studio: String,
        groupEntries: List<RawEpisodeEntry>,
    ): List<IndexedEpisode> {
        if (groupEntries.isEmpty()) return emptyList()

        val distinctSeasons = groupEntries.mapNotNull { it.seasonIndex }.distinct()
        if (distinctSeasons.size > 1) {
            return indexMultiSeasonEntries(studio, groupEntries)
        }

        // Проверяем, есть ли дубликаты или сбросы номеров серий (несколько сезонов в одном плоском списке).
        val rawNumbers = groupEntries.mapIndexed { idx, entry -> extractEpisodeNumber(entry.episode, idx + 1) }
        val hasDuplicateNumbers = rawNumbers.size != rawNumbers.distinct().size

        if (!hasDuplicateNumbers) {
            val ordered = orderFlatEpisodesAscending(groupEntries)
            return ordered.mapIndexed { idx, entry ->
                val rawLabel = entry.episode.scanlator?.takeIf { it.isNotBlank() } ?: source.name
                IndexedEpisode(
                    number = extractEpisodeNumber(entry.episode, idx + 1),
                    episode = entry.episode,
                    displayTitle = entry.episode.name.takeIf { it.isNotBlank() },
                    voiceover = studio,
                    rawLabel = rawLabel,
                )
            }
        }

        // Многосезонный плоский список с перезапусками/дубликатами номеров серий.
        // Если сайт отдаёт серии в обратном порядке (S2 ep12..1, S1 ep12..1), разворачиваем весь список.
        val likelyDescending = rawNumbers.size >= 2 && rawNumbers[0].episodeOrder() > rawNumbers[1].episodeOrder()
        val chronological = if (likelyDescending) groupEntries.asReversed() else groupEntries

        val seasonBuckets = mutableListOf<MutableList<RawEpisodeEntry>>()
        var currentBucket = mutableListOf<RawEpisodeEntry>()
        var seenInBucket = mutableSetOf<Int>()
        var lastNumInBucket = Long.MIN_VALUE

        chronological.forEachIndexed { idx, entry ->
            val num = extractEpisodeNumber(entry.episode, idx + 1)
            val isRestart = num in seenInBucket || (seenInBucket.isNotEmpty() && num.episodeOrder() < lastNumInBucket)
            if (isRestart && currentBucket.isNotEmpty()) {
                seasonBuckets += currentBucket
                currentBucket = mutableListOf()
                seenInBucket = mutableSetOf()
            }
            currentBucket += entry
            seenInBucket += num
            lastNumInBucket = num.episodeOrder()
        }
        if (currentBucket.isNotEmpty()) {
            seasonBuckets += currentBucket
        }

        val taggedEntries = buildList {
            seasonBuckets.forEachIndexed { bucketIdx, bucket ->
                val seasonNum = bucketIdx + 1
                bucket.forEach { entry ->
                    add(entry.copy(seasonIndex = seasonNum))
                }
            }
        }
        return indexMultiSeasonEntries(studio, taggedEntries)
    }

    private fun indexMultiSeasonEntries(
        studio: String,
        entries: List<RawEpisodeEntry>,
    ): List<IndexedEpisode> {
        val groupedBySeason = entries.groupBy { it.seasonIndex ?: 1 }
        val sortedSeasonKeys = groupedBySeason.keys.sorted()
        val multipleSeasons = sortedSeasonKeys.size > 1

        val result = mutableListOf<IndexedEpisode>()
        var lastRegular = 0

        for (seasonNum in sortedSeasonKeys) {
            val seasonEntries = orderFlatEpisodesAscending(groupedBySeason[seasonNum].orEmpty())
            val keys = seasonEntries.mapIndexed { index, entry -> extractEpisodeNumber(entry.episode, index + 1) }
            val first = keys.firstOrNull { it > 0 }
            val offset = if (first == null || first <= lastRegular) lastRegular else 0
            for ((index, entry) in seasonEntries.withIndex()) {
                // Fractional specials must not shift the numbers of regular episodes.
                val key = keys[index]
                val number = when {
                    key == 0 && lastRegular > 0 -> -lastRegular * 1000
                    key < 0 -> key - offset * 1000
                    else -> key + offset
                }
                lastRegular = maxOf(lastRegular, number)
                val ep = entry.episode
                val rawLabel = ep.scanlator?.takeIf { it.isNotBlank() } ?: source.name
                val baseTitle = ep.name.takeIf { it.isNotBlank() }
                val prefixedTitle = if (multipleSeasons) {
                    formatSeasonPrefixedTitle(seasonNum, baseTitle)
                } else {
                    baseTitle
                }
                result += IndexedEpisode(
                    number = number,
                    episode = ep,
                    displayTitle = prefixedTitle,
                    voiceover = studio,
                    rawLabel = rawLabel,
                )
            }
        }
        return result
    }

    private fun orderFlatEpisodesAscending(entries: List<RawEpisodeEntry>): List<RawEpisodeEntry> {
        if (entries.size <= 1) return entries
        val hasExplicitNumbers = entries.any { it.episode.episode_number >= 0f }
        return if (hasExplicitNumbers) {
            entries.sortedBy { if (it.episode.episode_number >= 0f) it.episode.episode_number else Float.MAX_VALUE }
        } else {
            val firstNum = extractEpisodeNumberFromName(entries.first().episode.name)
            val lastNum = extractEpisodeNumberFromName(entries.last().episode.name)
            if (firstNum != null && lastNum != null && firstNum > lastNum) {
                entries.asReversed()
            } else {
                entries
            }
        }
    }

    private fun formatSeasonPrefixedTitle(seasonNum: Int, title: String?): String {
        val prefix = "[S$seasonNum]"
        val trimmed = title?.trim().orEmpty()
        if (trimmed.isEmpty()) return prefix
        if (trimmed.startsWith(prefix, ignoreCase = true)) return trimmed
        return "$prefix $trimmed"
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
        private const val MAX_SEASONS = 12

        private val FRACTIONAL_EP_REGEX = Regex(
            """(?:(?:серия|эпизод|episode|ep\.?|сер\.?|#)\s*|s\d+\s*e)(\d+[.,]\d{1,3})\b""",
            RegexOption.IGNORE_CASE,
        )
        private val EXPLICIT_EP_REGEX = Regex(
            """(?:(?:серия|эпизод|episode|ep\.?|сер\.?|#)\s*|s\d+\s*e)(\d+)""",
            RegexOption.IGNORE_CASE,
        )
        private val SEASON_NUM_REGEX = Regex(
            """(?:сезон|season|s)\s*(\d+)""",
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
            if (ep.episode_number in 0f..1_000_000f) return episodeKey(ep.episode_number.toDouble())
            FRACTIONAL_EP_REGEX.find(ep.name)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                ?.takeIf { it in 0.0..1_000_000.0 }?.let { return episodeKey(it) }
            val fromName = extractEpisodeNumberFromName(ep.name)
            return (fromName ?: fallback).coerceAtLeast(0)
        }

        internal fun extractQuality(title: String, resolution: Int?): String {
            if (resolution != null && resolution > 0) return "${resolution}p"
            val match = QUALITY_REGEX.find(title)?.groupValues?.getOrNull(1)
            return if (match != null) "${match}p" else "Auto"
        }

        private fun qualityRank(quality: String): Int =
            QUALITY_REGEX.find(quality)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: quality.removeSuffix("p").toIntOrNull()
                ?: 500

        private fun extractYear(title: String): Int? =
            YEAR_REGEX.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()

        private fun extractSeasonNumberFromTitle(title: String): Int? =
            SEASON_NUM_REGEX.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }
}
