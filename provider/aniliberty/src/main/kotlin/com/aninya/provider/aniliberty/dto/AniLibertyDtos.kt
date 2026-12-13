package com.aninya.provider.aniliberty.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AniLibertyNameDto(
    val main: String = "",
    val english: String? = null,
    val alternative: String? = null,
)

@Serializable
data class AniLibertyTypeDto(
    val value: String? = null,
    val description: String? = null,
)

@Serializable
data class AniLibertyPublishDayDto(
    val value: Int? = null,
    val description: String? = null,
)

@Serializable
data class AniLibertyImageOptimizedDto(
    val src: String? = null,
    val preview: String? = null,
    val thumbnail: String? = null,
)

@Serializable
data class AniLibertyImageDto(
    val src: String? = null,
    val preview: String? = null,
    val thumbnail: String? = null,
    val optimized: AniLibertyImageOptimizedDto? = null,
) {
    fun bestPath(): String? = optimized?.src ?: src ?: optimized?.preview ?: preview ?: thumbnail
}

@Serializable
data class AniLibertyExternalTrackerDto(
    val id: Long? = null,
    val rating: Float? = null,
    val votes: Int? = null,
)

@Serializable
data class AniLibertyRatingDto(
    val average: Float? = null,
    val votes: Int? = null,
)

@Serializable
data class AniLibertyGenreDto(
    val id: Int = 0,
    val name: String = "",
)

@Serializable
data class AniLibertySegmentDto(
    val start: Int? = null,
    val stop: Int? = null,
)

@Serializable
data class AniLibertyEpisodeDto(
    val id: String = "",
    val name: String? = null,
    val ordinal: Double = 0.0,
    val duration: Int? = null,
    val opening: AniLibertySegmentDto? = null,
    val ending: AniLibertySegmentDto? = null,
    val preview: AniLibertyImageDto? = null,
    @SerialName("hls_480") val hls480: String? = null,
    @SerialName("hls_720") val hls720: String? = null,
    @SerialName("hls_1080") val hls1080: String? = null,
)

@Serializable
data class AniLibertyReleaseDto(
    val id: Long = 0L,
    val alias: String? = null,
    val name: AniLibertyNameDto = AniLibertyNameDto(),
    val type: AniLibertyTypeDto? = null,
    val year: Int? = null,
    val description: String? = null,
    val poster: AniLibertyImageDto? = null,
    @SerialName("is_ongoing") val isOngoing: Boolean = false,
    @SerialName("episodes_total") val episodesTotal: Int? = null,
    @SerialName("average_duration_of_episode") val avgDurationMinutes: Int? = null,
    @SerialName("publish_day") val publishDay: AniLibertyPublishDayDto? = null,
    val shikimori: AniLibertyExternalTrackerDto? = null,
    val mal: AniLibertyExternalTrackerDto? = null,
    val rating: AniLibertyRatingDto? = null,
    val genres: List<AniLibertyGenreDto> = emptyList(),
    @SerialName("background_covers") val backgroundCovers: List<AniLibertyImageDto> = emptyList(),
    val episodes: List<AniLibertyEpisodeDto> = emptyList(),
    @SerialName("latest_episode") val latestEpisode: AniLibertyEpisodeDto? = null,
)

@Serializable
data class AniLibertyScheduleItemDto(
    val release: AniLibertyReleaseDto,
)

@Serializable
data class AniLibertyCatalogResponseDto(
    val data: List<AniLibertyReleaseDto> = emptyList(),
)
