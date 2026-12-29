package com.aninya.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class AnimeStatus {
    ONGOING,
    RELEASED,
    ANONS,
    UNKNOWN,
}

@Serializable
enum class AnimeKind {
    TV,
    MOVIE,
    OVA,
    ONA,
    SPECIAL,
    UNKNOWN,
}

@Serializable
data class Anime(
    val id: String,
    val shikimoriId: Long? = null,
    val malId: Long? = null,
    val anilistId: Long? = null,
    val anilibertyId: Long? = null,
    val titleRu: String,
    val titleEn: String? = null,
    val titleRomaji: String? = null,
    val synonyms: List<String> = emptyList(),
    val description: String? = null,
    val posterUrl: String? = null,
    val bannerUrl: String? = null,
    val episodesTotal: Int? = null,
    val episodesAired: Int? = null,
    val status: AnimeStatus = AnimeStatus.UNKNOWN,
    val kind: AnimeKind = AnimeKind.UNKNOWN,
    val year: Int? = null,
    val score: Float? = null,
    val genres: List<String> = emptyList(),
    val seedColorArgb: Int? = null,
)

@Serializable
data class Episode(
    val animeId: String,
    val number: Int,
    val title: String? = null,
    val previewUrl: String? = null,
    val durationSeconds: Int? = null,
    val openingStartSec: Int? = null,
    val openingEndSec: Int? = null,
    val endingStartSec: Int? = null,
    val endingEndSec: Int? = null,
    val isFiller: Boolean = false,
    val isRecap: Boolean = false,
)

@Serializable
data class VoiceoverOption(
    val providerId: String,
    val studioName: String,
    val rawLabel: String,
    val isSubtitles: Boolean = false,
    val episodesCount: Int = 0,
    val maxEpisodeNumber: Int = 0,
)

@Serializable
data class VideoStream(
    val url: String,
    val quality: String,
    val providerId: String,
    val voiceover: String,
    val headers: Map<String, String> = emptyMap(),
    val audioTrackUrls: List<MediaTrack> = emptyList(),
    val subtitleTrackUrls: List<MediaTrack> = emptyList(),
    val mpvArgs: Map<String, String> = emptyMap(),
    val offlineQuality: String? = null,
    val offlineWorkId: String? = null,
)

@Serializable
data class MediaTrack(
    val url: String,
    val label: String,
    val language: String? = null,
)
