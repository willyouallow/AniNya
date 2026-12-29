package com.aninya.data.skip

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
enum class SkipSegmentType(private val labelRuRes: Int, private val skipActionRuRes: Int) {
    OPENING(TextRes.string.aninya_opening, TextRes.string.aninya_skip_opening),
    ENDING(TextRes.string.aninya_ending, TextRes.string.aninya_skip_ending),
    RECAP(TextRes.string.aninya_recap, TextRes.string.aninya_skip_recap);

    val labelRu: String get() = appText(labelRuRes)

    val skipActionRu: String get() = appText(skipActionRuRes)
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
