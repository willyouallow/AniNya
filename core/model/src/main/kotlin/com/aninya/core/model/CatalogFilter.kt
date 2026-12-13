package com.aninya.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class CatalogSourceMode(val label: String) {
    SHIKIMORI("Вся база"),
    ANILIBERTY("AniLiberty"),
}

@Serializable
enum class CatalogSort(val label: String) {
    POPULARITY("Популярные"),
    RATING("Высокий рейтинг"),
    FRESH("Новые релизы"),
    YEAR_DESC("По году"),
    NAME("По алфавиту"),
}

@Serializable
enum class CatalogSeason(val label: String, val apiValue: String) {
    WINTER("Зима", "winter"),
    SPRING("Весна", "spring"),
    SUMMER("Лето", "summer"),
    AUTUMN("Осень", "autumn"),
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
