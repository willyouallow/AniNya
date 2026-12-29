package com.aninya.core.model

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import kotlinx.serialization.Serializable

@Serializable
enum class CatalogSourceMode(private val labelRes: Int) {
    SHIKIMORI(TextRes.string.aninya_all_titles),
    ANILIBERTY(TextRes.string.aninya_aniliberty);

    val label: String get() = appText(labelRes)
}

@Serializable
enum class CatalogSort(private val labelRes: Int) {
    POPULARITY(TextRes.string.aninya_popular),
    RATING(TextRes.string.aninya_top_rated),
    FRESH(TextRes.string.aninya_new_releases),
    YEAR_DESC(TextRes.string.aninya_by_year),
    NAME(TextRes.string.aninya_alphabetical);

    val label: String get() = appText(labelRes)
}

@Serializable
enum class CatalogSeason(private val labelRes: Int, val apiValue: String) {
    WINTER(TextRes.string.aninya_winter, "winter"),
    SPRING(TextRes.string.aninya_spring, "spring"),
    SUMMER(TextRes.string.aninya_summer, "summer"),
    AUTUMN(TextRes.string.aninya_fall, "autumn");

    val label: String get() = appText(labelRes)
}

@Serializable
data class CatalogGenre(
    val id: String,
    val nameRu: String,
)

@Serializable
data class CatalogFilter(
    val sourceMode: CatalogSourceMode = CatalogSourceMode.SHIKIMORI,
    val query: String = "",
    val sort: CatalogSort = CatalogSort.POPULARITY,
    val status: AnimeStatus? = null,
    val kind: AnimeKind? = null,
    val year: Int? = null,
    val season: CatalogSeason? = null,
    val minScore: Int? = null,
    val genreIds: Set<String> = emptySet(),
) {
    val activeFiltersCount: Int
        get() = listOfNotNull(
            status,
            kind,
            year,
            season,
            minScore,
            sort.takeIf { it != CatalogSort.POPULARITY },
        ).size + genreIds.size

    fun resetFilters(): CatalogFilter = copy(
        sort = CatalogSort.POPULARITY,
        status = null,
        kind = null,
        year = null,
        season = null,
        minScore = null,
        genreIds = emptySet(),
    )
}
