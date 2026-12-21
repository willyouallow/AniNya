package com.aninya.data.catalog

import com.aninya.core.model.Episode

/**
 * Обогащает список серий (в первую очередь из внешних Aniyomi-расширений, у которых `SEpisode`
 * обычно не содержит `preview_url`, длительности и таймкодов OP/ED) за счёт каскада метаданных:
 *
 * 1. Собственные данные провайдера (если расширение передало `previewUrl` / уникальное название).
 * 2. Встроенный релиз AniLiberty (реальные покадровые превью, русские названия серий, длительность, OP/ED).
 * 3. AniList `streamingEpisodes` (реальные покадровые HD-превью + автокоррекция сдвига сезонов вроде `13..25` -> `1..13`).
 * 4. Скриншоты Shikimori (реальные 16:9 кадры аниме, детерминированно распределённые по сериям).
 */
object EpisodeMetadataEnricher {

    private val TRAILING_TAG_REGEX = Regex("""\s*(?:\[[^\]]*]|\([^)]*\))\s*$""")
    private val GENERIC_TITLE_REGEX = Regex(
        """^(?:(?:серия|эпизод|выпуск|episode|ep\.?|e|#)\s*)?\d+(?:\.\d+)?(?:\s*(?:серия|эпизод|выпуск|episode|ep\.?))?$""",
        RegexOption.IGNORE_CASE,
    )

    fun enrich(
        episodes: List<Episode>,
        builtInByNumber: Map<Int, Episode> = emptyMap(),
        extras: AnimeRichExtras = AnimeRichExtras(),
    ): List<Episode> {
        if (episodes.isEmpty()) return episodes

        val previews = extras.episodePreviews
        val previewByNum = if (previews.isNotEmpty()) {
            previews.associateBy { it.episodeNumber }
        } else {
            emptyMap()
        }

        // Если AniList хранит сквозную нумерацию сиквела (например, 13..25 для 2 сезона),
        // а расширение нумерует сезон с 1 (1..13), автоматически вычисляем сдвиг.
        val seasonShift = computeSeasonShift(episodes, previews)
        val fallbackDurationSec = extras.episodeDurationMin?.takeIf { it > 0 }?.times(60)
        val jikanByNum = extras.jikanEpisodes

        return episodes.map { ep ->
            val builtIn = builtInByNumber[ep.number]
            val aniPreview = if (seasonShift > 0) {
                previewByNum[ep.number + seasonShift] ?: previewByNum[ep.number]
            } else {
                previewByNum[ep.number]
            }
            val jikan = jikanByNum[ep.number]
            val shikiShot = pickScreenshotForEpisode(ep.number, extras.screenshots)

            val resolvedPreview = ep.previewUrl?.takeIf { it.isNotBlank() }
                ?: builtIn?.previewUrl?.takeIf { it.isNotBlank() }
                ?: aniPreview?.thumbnailUrl?.takeIf { it.isNotBlank() }
                ?: shikiShot

            val extTitle = ep.title?.trim()?.takeIf { it.isNotBlank() }
            val resolvedTitle = when {
                extTitle != null && !isGenericEpisodeTitle(extTitle) -> extTitle
                else -> builtIn?.title?.trim()?.takeIf { it.isNotBlank() && !isGenericEpisodeTitle(it) }
                    ?: aniPreview?.title?.trim()?.takeIf { it.isNotBlank() && !isGenericEpisodeTitle(it) }
                    ?: jikan?.title?.trim()?.takeIf { it.isNotBlank() && !isGenericEpisodeTitle(it) }
            }

            val resolvedDuration = ep.durationSeconds?.takeIf { it > 0 }
                ?: builtIn?.durationSeconds?.takeIf { it > 0 }
                ?: fallbackDurationSec

            ep.copy(
                title = resolvedTitle,
                previewUrl = resolvedPreview,
                durationSeconds = resolvedDuration,
                openingStartSec = ep.openingStartSec ?: builtIn?.openingStartSec,
                openingEndSec = ep.openingEndSec ?: builtIn?.openingEndSec,
                endingStartSec = ep.endingStartSec ?: builtIn?.endingStartSec,
                endingEndSec = ep.endingEndSec ?: builtIn?.endingEndSec,
                isFiller = ep.isFiller || (builtIn?.isFiller == true) || (jikan?.isFiller == true),
                isRecap = ep.isRecap || (builtIn?.isRecap == true) || (jikan?.isRecap == true),
            )
        }
    }

    fun pickScreenshotForEpisode(
        episodeNumber: Int,
        screenshots: List<String>,
    ): String? {
        if (screenshots.isEmpty()) return null
        val index = (episodeNumber - 1).coerceAtLeast(0) % screenshots.size
        return screenshots[index].takeIf { it.isNotBlank() }
    }

    fun isGenericEpisodeTitle(rawTitle: String?): Boolean {
        val trimmed = rawTitle?.trim().orEmpty()
        if (trimmed.isEmpty()) return true
        val withoutTag = TRAILING_TAG_REGEX.replace(trimmed, "").trim()
        val candidate = withoutTag.ifEmpty { trimmed }
        return GENERIC_TITLE_REGEX.matches(candidate)
    }

    private fun computeSeasonShift(
        episodes: List<Episode>,
        previews: List<EpisodePreviewInfo>,
    ): Int {
        if (episodes.isEmpty() || previews.isEmpty()) return 0
        val epMin = episodes.minOf { it.number }
        val epMax = episodes.maxOf { it.number }
        val alMin = previews.minOf { it.episodeNumber }
        val alMax = previews.maxOf { it.episodeNumber }
        val alSpan = alMax - alMin + 1
        // Требуем alMin > 2, чтобы отсутствие 1–2 серии в AniList не вызывало ложный сдвиг,
        // а также проверяем, что верхняя граница и плотность соответствуют сдвинутому сезону.
        val minRequiredPreviews = (episodes.size / 2).coerceAtLeast(1)
        return if (
            epMin == 1 &&
            alMin > 2 &&
            alMax > epMax &&
            epMax <= alSpan + 2 &&
            previews.size >= minRequiredPreviews
        ) {
            alMin - 1
        } else {
            0
        }
    }
}
