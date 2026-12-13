package com.aninya.provider.api

import com.aninya.core.common.AppResult
import com.aninya.core.model.Anime
import com.aninya.core.model.Episode
import com.aninya.core.model.VideoStream
import com.aninya.core.model.VoiceoverOption

data class ProviderSearchHit(
    val providerId: String,
    val remoteIdOrUrl: String,
    val title: String,
    val year: Int? = null,
    val posterUrl: String? = null,
)

/**
 * Единый контракт источника видеопотоков (нативный AniLiberty v3, будущий AniyomiBridge и др.).
 * Интерфейс не зависит от конкретного сайта и позволяет переключать источники под одной карточкой аниме.
 */
interface AnimeProvider {
    val id: String
    val displayName: String
    val isBuiltIn: Boolean

    suspend fun search(query: String): AppResult<List<ProviderSearchHit>>

    suspend fun getVoiceovers(remoteIdOrUrl: String): AppResult<List<VoiceoverOption>>

    suspend fun getEpisodes(
        animeId: String,
        remoteIdOrUrl: String,
        voiceover: String? = null,
    ): AppResult<List<Episode>>

    suspend fun getStreams(
        remoteIdOrUrl: String,
        episodeNumber: Int,
        voiceover: String? = null,
    ): AppResult<List<VideoStream>>
}

/**
 * Автоматически подбирает наиболее релевантный результат поиска провайдера для канонического тайтла.
 */
object SourceTitleMatcher {

    fun findBestMatch(
        anime: Anime,
        candidates: List<ProviderSearchHit>,
        minScore: Double = 0.72,
    ): ProviderSearchHit? = findRankedMatches(anime, candidates, minScore, maxCount = 1).firstOrNull()

    fun findRankedMatches(
        anime: Anime,
        candidates: List<ProviderSearchHit>,
        minScore: Double = 0.68,
        maxCount: Int = 4,
    ): List<ProviderSearchHit> {
        if (candidates.isEmpty()) return emptyList()
        val referenceTitles = buildList {
            add(anime.titleRu)
            anime.titleEn?.let { add(it) }
            anime.titleRomaji?.let { add(it) }
            addAll(anime.synonyms)
        }.filter { it.isNotBlank() }

        return candidates
            .map { hit -> hit to scoreCandidate(referenceTitles, anime.year, hit) }
            .filter { it.second >= minScore }
            .sortedByDescending { it.second }
            .take(maxCount)
            .map { it.first }
    }

    fun scoreCandidate(
        referenceTitles: List<String>,
        targetYear: Int?,
        candidate: ProviderSearchHit,
    ): Double {
        val titleScore = referenceTitles.maxOfOrNull { ref ->
            com.aninya.core.common.TitleNormalizer.jaroWinklerSimilarity(ref, candidate.title)
        } ?: 0.0
        val yearBonus = when {
            targetYear != null && candidate.year == targetYear -> 0.06
            targetYear != null && candidate.year != null && kotlin.math.abs(targetYear - candidate.year) > 1 -> -0.08
            else -> 0.0
        }
        return (titleScore + yearBonus).coerceIn(0.0, 1.0)
    }
}

/**
 * Нормализует названия студий озвучки и сортирует варианты по глобальному приоритету пользователя.
 */
object VoiceoverExtractor {

    private val canonicalAliases: List<Pair<Regex, String>> = listOf(
        Regex("anilibria|aniliberty|анилибрия|анилиберти", RegexOption.IGNORE_CASE) to "AniLiberty",
        Regex("studio\\s*band|студийная\\s*банда", RegexOption.IGNORE_CASE) to "Studio Band",
        Regex("dream\\s*cast|дрим\\s*каст", RegexOption.IGNORE_CASE) to "Dream Cast",
        Regex("anidub|анидаб", RegexOption.IGNORE_CASE) to "AniDUB",
        Regex("jam\\s*club|джем", RegexOption.IGNORE_CASE) to "Jam Club",
        Regex("sovet\\s*romantica|совет\\s*романтика", RegexOption.IGNORE_CASE) to "SovetRomantica",
        Regex("shiza|шиза", RegexOption.IGNORE_CASE) to "SHIZA Project",
        Regex("anistar|анистар", RegexOption.IGNORE_CASE) to "AniStar",
        Regex("субтитр|subtitles|\\bsub\\b", RegexOption.IGNORE_CASE) to "Субтитры",
    )

    fun normalizeStudio(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "Оригинал"
        return canonicalAliases.firstOrNull { (pattern, _) -> pattern.containsMatchIn(trimmed) }?.second
            ?: trimmed
    }

    fun isSubtitles(raw: String): Boolean =
        Regex("субтитр|subtitles|\\bsub\\b", RegexOption.IGNORE_CASE).containsMatchIn(raw)

    fun sortByUserPriority(
        options: List<VoiceoverOption>,
        priority: List<String>,
    ): List<VoiceoverOption> {
        val rankMap = priority.withIndex().associate { (i, name) -> name.lowercase() to i }
        return options.sortedWith(
            compareBy<VoiceoverOption> { rankMap[it.studioName.lowercase()] ?: Int.MAX_VALUE }
                .thenByDescending { it.episodesCount }
                .thenBy { it.studioName },
        )
    }
}
