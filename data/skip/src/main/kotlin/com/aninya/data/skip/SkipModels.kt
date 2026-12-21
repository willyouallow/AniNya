package com.aninya.data.skip

enum class SkipSegmentType(val labelRu: String, val skipActionRu: String) {
    OPENING("Опенинг", "Пропустить опенинг"),
    ENDING("Эндинг", "Пропустить эндинг"),
    RECAP("Рекап", "Пропустить рекап"),
}

enum class SkipSource(val displayName: String) {
    ANILIBERTY("AniLiberty"),
    ANISKIP("AniSkip"),
    CHAPTERS("Главы"),
}

data class ChapterMarker(
    val title: String,
    val startSec: Double,
)

data class SkipSegment(
    val type: SkipSegmentType,
    val startSec: Double,
    val endSec: Double,
    val source: SkipSource,
) {
    val isValid: Boolean
        get() = endSec > startSec + 2.0

    fun contains(positionSec: Double): Boolean =
        isValid && positionSec >= startSec && positionSec < endSec
}

data class EpisodeSkipTimes(
    val segments: List<SkipSegment> = emptyList(),
) {
    val opening: SkipSegment?
        get() = segments.firstOrNull { it.type == SkipSegmentType.OPENING }

    val ending: SkipSegment?
        get() = segments.firstOrNull { it.type == SkipSegmentType.ENDING }

    fun activeSegmentAt(positionSec: Double): SkipSegment? =
        segments.firstOrNull { it.contains(positionSec) }
}
