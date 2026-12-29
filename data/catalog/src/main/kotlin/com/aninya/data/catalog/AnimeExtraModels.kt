package com.aninya.data.catalog

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.Anime

data class RelatedAnimeItem(
    val relationLabel: String,
    val anime: Anime,
)

data class AnimeTrailer(
    val name: String,
    val url: String,
)

data class AnimeCharacterItem(
    val id: String,
    val nameRu: String,
    val nameOriginal: String? = null,
    val roleRu: String = appText(TextRes.string.aninya_supporting),
    val isMain: Boolean = false,
    val imageUrl: String? = null,
    val seiyuuName: String? = null,
    val seiyuuImageUrl: String? = null,
    val seiyuuId: Long? = null,
)

data class EpisodePreviewInfo(
    val episodeNumber: Int,
    val thumbnailUrl: String,
    val title: String? = null,
)

data class AnimeThemes(
    val openings: List<String> = emptyList(),
    val endings: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = openings.isEmpty() && endings.isEmpty()
}

data class AnimeRichExtras(
    val studios: List<String> = emptyList(),
    val ageRating: String? = null,
    val episodeDurationMin: Int? = null,
    val nextEpisodeAtIso: String? = null,
    val trailers: List<AnimeTrailer> = emptyList(),
    val related: List<RelatedAnimeItem> = emptyList(),
    val similar: List<Anime> = emptyList(),
    val characters: List<AnimeCharacterItem> = emptyList(),
    val screenshots: List<String> = emptyList(),
    val episodePreviews: List<EpisodePreviewInfo> = emptyList(),
    val jikanEpisodes: Map<Int, JikanEpisodeMeta> = emptyMap(),
    val themes: AnimeThemes = AnimeThemes(),
)

data class PersonalRecommendations(
    val basedOnTitle: String?,
    val items: List<Anime>,
)
