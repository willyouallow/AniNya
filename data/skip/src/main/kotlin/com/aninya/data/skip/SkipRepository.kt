package com.aninya.data.skip

import com.aninya.core.model.Episode
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Репозиторий таймкодов OP/ED/Recap с приоритетом:
 * 1) Точные таймкоды из провайдера (AniLiberty);
 * 2) Фоллбэк и дообогащение недостающих сегментов из AniSkip API по malId.
 */
@Singleton
class SkipRepository @Inject constructor(
    private val aniSkipRemoteSource: AniSkipRemoteSource,
) {
    private val remoteCache = ConcurrentHashMap<String, List<SkipSegment>>()

    suspend fun getSkipTimes(
        episode: Episode,
        malId: Long?,
        episodeLengthSec: Double = 0.0,
    ): EpisodeSkipTimes {
        val localSegments = extractProviderSegments(episode)
        val hasOpening = localSegments.any { it.type == SkipSegmentType.OPENING }
        val hasEnding = localSegments.any { it.type == SkipSegmentType.ENDING }

        // Если и опенинг, и эндинг уже есть от AniLiberty — сеть не дёргаем.
        if (hasOpening && hasEnding) {
            return EpisodeSkipTimes(localSegments.sortedBy { it.startSec })
        }

        val remoteSegments = if (malId != null && malId > 0L) {
            val cacheKey = "$malId:${episode.number}"
            remoteCache[cacheKey] ?: aniSkipRemoteSource
                .fetchSkipSegments(malId, episode.number, episodeLengthSec)
                .also { fetched ->
                    // Не кешируем пустые ответы (например до загрузки длительности серии или при обрыве сети).
                    if (fetched.isNotEmpty()) {
                        remoteCache[cacheKey] = fetched
                    }
                }
        } else {
            emptyList()
        }

        val merged = mergeSegments(localSegments, remoteSegments)
        return EpisodeSkipTimes(merged)
    }

    internal fun extractProviderSegments(episode: Episode): List<SkipSegment> {
        val list = mutableListOf<SkipSegment>()
        val opStart = episode.openingStartSec
        val opEnd = episode.openingEndSec
        if (opStart != null && opEnd != null && opEnd > opStart + 2) {
            list += SkipSegment(
                type = SkipSegmentType.OPENING,
                startSec = opStart.toDouble(),
                endSec = opEnd.toDouble(),
                source = SkipSource.ANILIBERTY,
            )
        }
        val edStart = episode.endingStartSec
        val edEnd = episode.endingEndSec
        if (edStart != null && edEnd != null && edEnd > edStart + 2) {
            list += SkipSegment(
                type = SkipSegmentType.ENDING,
                startSec = edStart.toDouble(),
                endSec = edEnd.toDouble(),
                source = SkipSource.ANILIBERTY,
            )
        }
        return list
    }

    internal fun mergeSegments(
        primary: List<SkipSegment>,
        fallback: List<SkipSegment>,
    ): List<SkipSegment> {
        val byType = linkedMapOf<SkipSegmentType, SkipSegment>()
        fallback.filter { it.isValid }.forEach { seg ->
            byType.putIfAbsent(seg.type, seg)
        }
        primary.filter { it.isValid }.forEach { seg ->
            byType[seg.type] = seg
        }
        return byType.values.sortedBy { it.startSec }
    }
}
