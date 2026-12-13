package com.aninya.data.catalog

import com.aninya.core.model.Anime

data class RelatedAnimeItem(
    val relationLabel: String,
    val anime: Anime,
)

data class AnimeTrailer(
    val name: String,
    val url: String,
)

data class AnimeRichExtras(
    val studios: List<String> = emptyList(),
    val ageRating: String? = null,
    val episodeDurationMin: Int? = null,
    val nextEpisodeAtIso: String? = null,
    val trailers: List<AnimeTrailer> = emptyList(),
    val related: List<RelatedAnimeItem> = emptyList(),
    val similar: List<Anime> = emptyList(),
)

data class PersonalRecommendations(
    val basedOnTitle: String?,
    val items: List<Anime>,
)
