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

    private val PARENTHETICAL_YEAR_REGEX = Regex("""[\(\[]\s*((?:19|20)\d{2})\s*[\)\]]""")
    private val PARENTHETICAL_TAG_REGEX = Regex("""[\(\[][^)\]]*[\)\]]""")

    fun scoreCandidate(
        referenceTitles: List<String>,
        targetYear: Int?,
        candidate: ProviderSearchHit,
    ): Double {
        val candidateYear = candidate.year ?: extractYearFromTitle(candidate.title)
        val cleanCandidate = stripParentheticalTags(candidate.title)

        val titleScore = referenceTitles.maxOfOrNull { ref ->
            computeTitleSimilarity(ref, cleanCandidate)
        } ?: 0.0

        val yearBonus = when {
            targetYear != null && candidateYear != null -> {
                val diff = kotlin.math.abs(targetYear - candidateYear)
                when {
                    diff == 0 -> 0.06
                    diff == 1 -> 0.0
                    diff == 2 -> -0.18
                    else -> -0.45
                }
            }
            else -> 0.0
        }
        return (titleScore + yearBonus).coerceIn(0.0, 1.0)
    }

    private fun extractYearFromTitle(title: String): Int? =
        PARENTHETICAL_YEAR_REGEX.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()

    private fun stripParentheticalTags(raw: String): String =
        PARENTHETICAL_TAG_REGEX.replace(raw, " ").trim().ifEmpty { raw }

    private fun computeTitleSimilarity(refRaw: String, candRaw: String): Double {
        val refClean = stripParentheticalTags(refRaw)
        val jw = com.aninya.core.common.TitleNormalizer.jaroWinklerSimilarity(refClean, candRaw)
        val refTokens = tokenize(refClean)
        val candTokens = tokenize(candRaw)
        if (refTokens.isEmpty() || candTokens.isEmpty()) return jw
        if (refTokens == candTokens) return 1.0

        val refCounts = refTokens.groupingBy { it }.eachCount()
        val candCounts = candTokens.groupingBy { it }.eachCount()
        var intersection = 0
        for ((token, count) in refCounts) {
            intersection += minOf(count, candCounts[token] ?: 0)
        }
        val tokenDice = (2.0 * intersection) / (refTokens.size + candTokens.size).toDouble()

        val blended = 0.50 * jw + 0.50 * tokenDice

        // Защита от ложных совпадений коротких 1-словных названий ("Монстр" -> "Девушка-монстр" / "Monster Musume"):
        // если эталон состоит из 1 слова, а кандидат содержит дополнительные смысловые слова, ограничиваем скор по tokenDice.
        if (refTokens.size == 1 && candTokens.size >= 2) {
            return minOf(blended, tokenDice)
        }
        if (candTokens.size == 1 && refTokens.size >= 2) {
            return minOf(blended, tokenDice)
        }
        return blended
    }

    private fun tokenize(raw: String): List<String> =
        com.aninya.core.common.TitleNormalizer.stripSeasonNoise(raw)
            .split(' ')
            .filter { it.isNotBlank() }
}

/**
 * Нормализует названия студий озвучки и сортирует варианты по глобальному приоритету пользователя.
 */
object VoiceoverExtractor {

    private val subtitlesRegex = Regex("субтитр|subtitles|\\bsub\\b", RegexOption.IGNORE_CASE)

    private val studioAliases: List<Pair<Regex, String>> = listOf(
        Regex("anilibria|aniliberty|анилибрия|анилиберти", RegexOption.IGNORE_CASE) to "AniLiberty",
        Regex("studio\\s*band|студийная\\s*банда", RegexOption.IGNORE_CASE) to "Studio Band",
        Regex("dream\\s*cast|дрим\\s*каст", RegexOption.IGNORE_CASE) to "Dream Cast",
        Regex("anidub|анидаб", RegexOption.IGNORE_CASE) to "AniDUB",
        Regex("jam\\s*club|джем", RegexOption.IGNORE_CASE) to "Jam Club",
        Regex("sovet\\s*romantica|совет\\s*романтика", RegexOption.IGNORE_CASE) to "SovetRomantica",
        Regex("shiza|шиза", RegexOption.IGNORE_CASE) to "SHIZA Project",
        Regex("anistar|анистар", RegexOption.IGNORE_CASE) to "AniStar",
    )

    fun normalizeStudio(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "Оригинал"
        val matchedStudio = studioAliases.firstOrNull { (pattern, _) -> pattern.containsMatchIn(trimmed) }?.second
        val isSub = subtitlesRegex.containsMatchIn(trimmed)
        return when {
            isSub && matchedStudio != null -> "$matchedStudio (Субтитры)"
            isSub -> "Субтитры"
            matchedStudio != null -> matchedStudio
            else -> trimmed
        }
    }

    fun isSubtitles(raw: String): Boolean = subtitlesRegex.containsMatchIn(raw)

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
