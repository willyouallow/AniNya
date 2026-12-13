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
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Изолированный адаптер: превращает любой загруженный Aniyomi `AnimeCatalogueSource`
 * в безопасный `AnimeProvider` AniNya с таймаутами, перехватом ошибок и нормализацией студий озвучки.
 */
class AniyomiExtensionAdapter(
    private val pkg: String,
    private val source: AnimeCatalogueSource,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AnimeProvider {

    override val id: String = "aniyomi:$pkg:${source.id}"
    override val displayName: String = source.name
    override val isBuiltIn: Boolean = false

    private val cachedEpisodesByRemote = ConcurrentHashMap<String, List<SEpisode>>()

    override suspend fun search(query: String): AppResult<List<ProviderSearchHit>> = safeCall("поиска") {
        val page = source.getSearchAnime(1, query, source.getFilterList())
        page.animes.map { anime ->
            ProviderSearchHit(
                providerId = id,
                remoteIdOrUrl = anime.url,
                title = anime.title,
                year = extractYear(anime.title),
                posterUrl = anime.thumbnail_url,
            )
        }
    }

    override suspend fun getVoiceovers(remoteIdOrUrl: String): AppResult<List<VoiceoverOption>> = safeCall("списка озвучек") {
        val rawEpisodes = fetchRawEpisodes(remoteIdOrUrl)
        val grouped = rawEpisodes.groupBy { ep ->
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
            grouped.map { (studio, eps) ->
                val rawSample = eps.firstOrNull()?.scanlator ?: studio
                VoiceoverOption(
                    providerId = id,
                    studioName = studio,
                    rawLabel = rawSample,
                    isSubtitles = VoiceoverExtractor.isSubtitles(rawSample),
                    episodesCount = eps.map { extractEpisodeNumber(it, 0) }.distinct().size,
                )
            }
        }
    }

    override suspend fun getEpisodes(
        animeId: String,
        remoteIdOrUrl: String,
        voiceover: String?,
    ): AppResult<List<Episode>> = safeCall("списка серий") {
        val rawEpisodes = fetchRawEpisodes(remoteIdOrUrl)
        val filtered = if (!voiceover.isNullOrBlank()) {
            val matching = rawEpisodes.filter { ep ->
                val raw = ep.scanlator?.takeIf { it.isNotBlank() } ?: source.name
                VoiceoverExtractor.normalizeStudio(raw).equals(voiceover, ignoreCase = true)
            }
            matching.ifEmpty { rawEpisodes }
        } else {
            rawEpisodes
        }

        filtered
            .sortedBy { it.episode_number.takeIf { n -> n > 0f } ?: Float.MAX_VALUE }
            .mapIndexed { index, ep ->
                val epNum = extractEpisodeNumber(ep, index + 1)
                Episode(
                    animeId = animeId,
                    number = epNum,
                    title = ep.name.takeIf { it.isNotBlank() },
                    previewUrl = ep.preview_url,
                )
            }
            .distinctBy { it.number }
            .sortedBy { it.number }
    }

    override suspend fun getStreams(
        remoteIdOrUrl: String,
        episodeNumber: Int,
        voiceover: String?,
    ): AppResult<List<VideoStream>> = safeCall("видеопотоков") {
        val rawEpisodes = fetchRawEpisodes(remoteIdOrUrl)
        val matchingEpisodes = rawEpisodes.filterIndexed { index, ep ->
            extractEpisodeNumber(ep, index + 1) == episodeNumber
        }
        val targetEpisode = matchingEpisodes.firstOrNull { ep ->
            voiceover.isNullOrBlank() ||
                VoiceoverExtractor.normalizeStudio(ep.scanlator ?: source.name).equals(voiceover, ignoreCase = true)
        } ?: matchingEpisodes.firstOrNull()
            ?: return@safeCall emptyList()

        val hosters = runCatching { source.getHosterList(targetEpisode) }.getOrDefault(emptyList())
        val fallbackDirectVideos = if (hosters.isEmpty()) {
            runCatching { source.getVideoList(targetEpisode) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val effectiveHosters = if (hosters.isNotEmpty()) {
            hosters
        } else if (fallbackDirectVideos.isNotEmpty()) {
            with(Hoster) { fallbackDirectVideos.toHosterList() }
        } else {
            emptyList()
        }

        val allStreams = mutableListOf<VideoStream>()
        val sourceHeaders = (source as? AnimeHttpSource)?.headers?.toMultimap()
            ?.mapValues { (_, values) -> values.lastOrNull().orEmpty() }
            .orEmpty()

        val httpSource = source as? AnimeHttpSource
        for (hoster in effectiveHosters) {
            val videos = runCatching { source.getVideoList(hoster) }.getOrDefault(emptyList())
            for (video in videos) {
                val resolved = if (httpSource != null && !video.initialized && video.videoUrl.isBlank()) {
                    runCatching { httpSource.resolveVideo(video) }.getOrNull() ?: video
                } else {
                    video
                }
                val finalUrl = resolved.videoUrl.ifBlank { continue }
                val mergedHeaders = buildMap {
                    putAll(sourceHeaders)
                    resolved.headers?.forEach { (k, v) -> put(k, v) }
                }
                val rawLabel = listOfNotNull(
                    hoster.hosterName.takeIf { it.isNotBlank() && it != Hoster.NO_HOSTER_LIST },
                    resolved.videoTitle.takeIf { it.isNotBlank() },
                    targetEpisode.scanlator?.takeIf { it.isNotBlank() },
                ).joinToString(" • ")

                val normalizedStudio = voiceover?.takeIf { it.isNotBlank() }
                    ?: VoiceoverExtractor.normalizeStudio(rawLabel.ifBlank { source.name })
                val quality = extractQuality(resolved.videoTitle, resolved.resolution)

                allStreams += VideoStream(
                    url = finalUrl,
                    quality = quality,
                    providerId = id,
                    voiceover = normalizedStudio,
                    headers = mergedHeaders,
                    audioTrackUrls = resolved.audioTracks.map { MediaTrack(url = it.url, label = it.lang, language = it.lang) },
                    subtitleTrackUrls = resolved.subtitleTracks.map { MediaTrack(url = it.url, label = it.lang, language = it.lang) },
                )
            }
        }

        val voiceFiltered = if (!voiceover.isNullOrBlank()) {
            allStreams.filter { it.voiceover.equals(voiceover, ignoreCase = true) }.ifEmpty { allStreams }
        } else {
            allStreams
        }

        voiceFiltered
            .distinctBy { it.url }
            .sortedByDescending { qualityRank(it.quality) }
    }

    private suspend fun fetchRawEpisodes(remoteIdOrUrl: String): List<SEpisode> {
        cachedEpisodesByRemote[remoteIdOrUrl]?.let { return it }
        val sAnime = SAnime.create().apply { url = remoteIdOrUrl }
        val eps = source.getEpisodeList(sAnime)
        if (eps.isNotEmpty()) {
            cachedEpisodesByRemote[remoteIdOrUrl] = eps
        }
        return eps
    }

    private suspend fun <T> safeCall(
        operation: String,
        block: suspend () -> T,
    ): AppResult<T> = withContext(ioDispatcher) {
        runCatching {
            withTimeout(TIMEOUT_MS) {
                block()
            }
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { err ->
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
            },
        )
    }

    companion object {
        private const val TIMEOUT_MS = 25_000L
        private val EPISODE_NUMBER_REGEX = Regex("(\\d+)")
        private val YEAR_REGEX = Regex("\\b(19\\d{2}|20\\d{2})\\b")
        private val QUALITY_REGEX = Regex("(\\d{3,4})\\s*p", RegexOption.IGNORE_CASE)

        internal fun extractEpisodeNumber(ep: SEpisode, fallback: Int): Int {
            if (ep.episode_number > 0f) return ep.episode_number.roundToInt().coerceAtLeast(1)
            val fromName = EPISODE_NUMBER_REGEX.find(ep.name)?.groupValues?.getOrNull(1)?.toIntOrNull()
            return (fromName ?: fallback).coerceAtLeast(1)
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
