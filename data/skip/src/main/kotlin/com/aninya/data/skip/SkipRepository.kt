package com.aninya.data.skip

import com.aninya.core.model.Episode
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Репозиторий таймкодов OP/ED/Recap с приоритетом:
 * 1) Точные таймкоды из провайдера (AniLiberty);
 * 2) Фоллбэк и дообогащение недостающих сегментов из AniSkip API по `malId`
 *    (с ограниченным LRU-кэшем на 200 записей и negative-кэшированием 404);
 * 3) Фоллбэк на MKV-главы ([chaptersToSkipSegments]), если ни провайдер, ни AniSkip не вернули таймкоды.
 */
@Singleton
class SkipRepository @Inject constructor(
    private val aniSkipRemoteSource: AniSkipRemoteSource,
) {
    private data class SkipCacheKey(
        val malId: Long,
        val episodeNumber: Int,
        val hasRealDuration: Boolean,
    )

    private val cacheLock = Any()
    private val remoteCache = object : LinkedHashMap<SkipCacheKey, List<SkipSegment>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SkipCacheKey, List<SkipSegment>>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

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
            val hasRealDuration = episodeLengthSec > 0.0
            val exactKey = SkipCacheKey(malId, episode.number, hasRealDuration)
            val cached = synchronized(cacheLock) {
                // Если уже есть кэш с реальной длительностью, используем его даже при повторном запросе без длительности.
                remoteCache[SkipCacheKey(malId, episode.number, true)]
                    ?: if (!hasRealDuration) remoteCache[exactKey] else null
            }
            if (cached != null) {
                cached
            } else {
                when (val result = aniSkipRemoteSource.fetchSkipResult(malId, episode.number, episodeLengthSec)) {
                    is AniSkipFetchResult.Found -> {
                        synchronized(cacheLock) {
                            remoteCache[exactKey] = result.segments
                        }
                        result.segments
                    }
                    AniSkipFetchResult.NotFound -> {
                        // Negative-кэширование HTTP 404 (не повторяем бесполезные запросы к AniSkip).
                        synchronized(cacheLock) {
                            remoteCache[exactKey] = emptyList()
                        }
                        emptyList()
                    }
                    AniSkipFetchResult.Error -> emptyList()
                }
            }
        } else {
            emptyList()
        }

        val merged = mergeSegments(localSegments, remoteSegments)
        return EpisodeSkipTimes(merged)
    }

    fun chaptersToSkipSegments(
        chapters: List<ChapterMarker>,
        durationSec: Double,
    ): List<SkipSegment> = Companion.chaptersToSkipSegments(chapters, durationSec)

    internal fun cacheSize(): Int = synchronized(cacheLock) { remoteCache.size }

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
        // Поддерживаем несколько сегментов одного типа (например, два рекапа или OP + mixed-OP),
        // при этом сегменты из primary приоритетны для своего типа.
        val validPrimary = primary.filter { it.isValid }
        val primaryTypes = validPrimary.mapTo(mutableSetOf()) { it.type }
        val validFallback = fallback.filter { it.isValid && it.type !in primaryTypes }
        return (validPrimary + validFallback).sortedBy { it.startSec }
    }

    companion object {
        const val MAX_CACHE_ENTRIES = 200
        private const val MAX_CHAPTER_SKIP_DURATION_SEC = 240.0

        private val OPENING_CHAPTER_REGEX = Regex(
            pattern = """(^|\b)(op\d*|opening|intro|опенинг|заставка)(\b|$)""",
            option = RegexOption.IGNORE_CASE,
        )
        private val ENDING_CHAPTER_REGEX = Regex(
            pattern = """(^|\b)(ed\d*|ending|outro|credits|эндинг|титры)(\b|$)""",
            option = RegexOption.IGNORE_CASE,
        )
        private val RECAP_CHAPTER_REGEX = Regex(
            pattern = """(^|\b)(recap|previously|рекап|ранее)(\b|$)""",
            option = RegexOption.IGNORE_CASE,
        )

        /**
         * Конвертирует MKV-главы (OP / ED / Recap) в фоллбэк-сегменты пропуска,
         * если AniLiberty и AniSkip не вернули таймкоды.
         */
        fun chaptersToSkipSegments(
            chapters: List<ChapterMarker>,
            durationSec: Double,
        ): List<SkipSegment> {
            if (chapters.isEmpty()) return emptyList()
            val sorted = chapters.sortedBy { it.startSec }
            val result = mutableListOf<SkipSegment>()
            for (i in sorted.indices) {
                val chapter = sorted[i]
                val type = classifyChapterTitle(chapter.title) ?: continue
                val startSec = chapter.startSec.coerceAtLeast(0.0)
                val nextStart = sorted.getOrNull(i + 1)?.startSec
                val endSec = nextStart ?: durationSec
                val segLen = endSec - startSec
                if (segLen > 2.0 && segLen <= MAX_CHAPTER_SKIP_DURATION_SEC) {
                    result += SkipSegment(
                        type = type,
                        startSec = startSec,
                        endSec = endSec,
                        source = SkipSource.CHAPTERS,
                    )
                }
            }
            return result
        }

        private fun classifyChapterTitle(title: String): SkipSegmentType? {
            val clean = title.trim()
            if (clean.isEmpty()) return null
            return when {
                OPENING_CHAPTER_REGEX.containsMatchIn(clean) -> SkipSegmentType.OPENING
                ENDING_CHAPTER_REGEX.containsMatchIn(clean) -> SkipSegmentType.ENDING
                RECAP_CHAPTER_REGEX.containsMatchIn(clean) -> SkipSegmentType.RECAP
                else -> null
            }
        }
    }
}
