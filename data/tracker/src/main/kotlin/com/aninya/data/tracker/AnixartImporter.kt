package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.room.withTransaction
import com.aninya.core.database.AniNyaDatabase
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.common.TitleNormalizer
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.model.Anime
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.CatalogSourceMode
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import javax.inject.Inject

data class AnixartRawItem(
    val title: String,
    val originalTitle: String? = null,
    val status: WatchStatus,
    val episodesWatched: Int = 0,
    val score: Int = 0,
    val malId: Long? = null,
    val shikimoriId: Long? = null,
)

data class AnixartMatchedItem(
    val raw: AnixartRawItem,
    val anime: Anime,
    val confidence: Double,
)

data class AnixartImportPreview(
    val totalParsed: Int,
    val matched: List<AnixartMatchedItem>,
    val unmatched: List<AnixartRawItem>,
)

/**
 * Мастер импорта списков из Anixart:
 * - Парсит JSON-выгрузки (форматы anixart-to-shikimori, списки по статусам и плоский массив закладок).
 * - Сопоставляет тайтлы по `shikimoriId` / `malId`, локальному кэшу, AniLiberty и с фоллбэком на поиск Shikimori через Jaro-Winkler.
 * - Сохраняет настройки уведомлений, пересмотры и заметки существующих записей и умеет ставить импорт в очередь Shikimori.
 */
class AnixartImporter @Inject constructor(
    private val database: AniNyaDatabase,
    private val catalogRepository: CatalogRepository,
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun analyzeExportJson(
        rawJson: String,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): AppResult<AnixartImportPreview> = withContext(ioDispatcher) {
        val parsed = runCatching { parseAnixartJson(json, rawJson) }
            .getOrElse { return@withContext AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_read_anixart_json, it.message), it)) }

        if (parsed.isEmpty()) {
            return@withContext AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_no_anixart_titles_found_in_json)))
        }

        // Предзагружаем все известные Shikimori/MAL ID пакетно в anime_cache.
        val knownIds = parsed.mapNotNull { it.shikimoriId ?: it.malId }.filter { it > 0L }.distinct()
        if (knownIds.isNotEmpty()) {
            runCatching { catalogRepository.ensureShikimoriAnimesCached(knownIds) }
        }

        val allCached = animeDao.getAll()
        val cachedByShiki = allCached.mapNotNull { e -> e.shikimoriId?.let { it to e } }.toMap()
        val cachedByMal = allCached.mapNotNull { e -> e.malId?.let { it to e } }.toMap()
        val matched = mutableListOf<AnixartMatchedItem>()
        val unmatched = mutableListOf<AnixartRawItem>()

        parsed.forEachIndexed { idx, item ->
            onProgress(idx + 1, parsed.size)

            val localMatch = item.shikimoriId?.let { cachedByShiki[it] }
                ?: item.malId?.let { cachedByMal[it] ?: cachedByShiki[it] }
                ?: item.shikimoriId?.let { cachedByMal[it] }
            if (localMatch != null) {
                matched += AnixartMatchedItem(
                    raw = item,
                    anime = localMatch.toBriefAnime(),
                    confidence = 1.0,
                )
                return@forEachIndexed
            }

            val query = item.title.ifBlank { item.originalTitle.orEmpty() }
            val libriaCandidates = (catalogRepository.search(query) as? AppResult.Success)?.data.orEmpty()
            var best = findBestMatch(item, libriaCandidates)

            // Фоллбэк на поиск по полной базе Shikimori, если AniLiberty не нашёл подходящий тайтл.
            if (best == null || best.second < 0.72) {
                val shikiCandidates = (
                    catalogRepository.loadCatalog(
                        filter = CatalogFilter(sourceMode = CatalogSourceMode.SHIKIMORI, query = query),
                        page = 1,
                        limit = 10,
                    ) as? AppResult.Success
                )?.data.orEmpty()
                val shikiBest = findBestMatch(item, shikiCandidates)
                if (shikiBest != null && (best == null || shikiBest.second > best.second)) {
                    best = shikiBest
                }
            }

            // Если есть оригинальное название и совпадение всё ещё слабое — пробуем поиск на Shikimori по оригиналу.
            val origQuery = item.originalTitle?.takeIf { it.isNotBlank() && !it.equals(query, ignoreCase = true) }
            if ((best == null || best.second < 0.72) && origQuery != null) {
                val origCandidates = (
                    catalogRepository.loadCatalog(
                        filter = CatalogFilter(sourceMode = CatalogSourceMode.SHIKIMORI, query = origQuery),
                        page = 1,
                        limit = 10,
                    ) as? AppResult.Success
                )?.data.orEmpty()
                val origBest = findBestMatch(item, origCandidates)
                if (origBest != null && (best == null || origBest.second > best.second)) {
                    best = origBest
                }
            }

            if (best != null && best.second >= 0.72) {
                matched += AnixartMatchedItem(raw = item, anime = best.first, confidence = best.second)
            } else {
                unmatched += item
            }
        }

        AppResult.Success(
            AnixartImportPreview(
                totalParsed = parsed.size,
                matched = matched,
                unmatched = unmatched,
            ),
        )
    }

    suspend fun commitImport(
        preview: AnixartImportPreview,
        alsoSyncShikimori: Boolean = false,
    ): Int = withContext(ioDispatcher) {
        database.withTransaction {
            val now = System.currentTimeMillis()
            var imported = 0
            val titles = catalogRepository.cacheAnimeList(preview.matched.map { it.anime })
            for ((index, item) in preview.matched.withIndex()) {
                val anime = titles[index]
                val existing = libraryDao.getEntry(anime.id)
                val mergedScore = if (item.raw.score > 0) item.raw.score.coerceIn(1, 10) else existing?.score ?: 0
                val mergedEpisodes = maxOf(existing?.watchedEpisodesCount ?: 0, item.raw.episodesWatched)
                libraryDao.upsert(
                    LibraryEntryEntity(
                        animeId = anime.id,
                        status = item.raw.status,
                        score = mergedScore,
                        watchedEpisodesCount = mergedEpisodes,
                        preferredProviderId = existing?.preferredProviderId ?: "aniliberty",
                        preferredVoiceover = existing?.preferredVoiceover ?: "AniLiberty",
                        notifyNewEpisodes = existing?.notifyNewEpisodes ?: true,
                        lastNotifiedEpisode = existing?.lastNotifiedEpisode ?: 0,
                        rewatchCount = existing?.rewatchCount ?: 0, userNote = existing?.userNote,
                        updatedAt = now,
                    ),
                )
                if (alsoSyncShikimori) {
                    shikimoriSyncRepository.enqueueRateUpsert(
                        animeId = anime.id,
                        shikimoriId = anime.shikimoriId ?: item.raw.shikimoriId,
                        status = item.raw.status,
                        episodes = mergedEpisodes,
                        rewatchCount = existing?.rewatchCount ?: 0, userNote = existing?.userNote,
                        score = mergedScore,
                    )
                }
                imported++
            }
            imported
        }
    }

    private fun findBestMatch(item: AnixartRawItem, candidates: List<Anime>): Pair<Anime, Double>? =
        candidates
            .map { cand ->
                val scoreRu = TitleNormalizer.jaroWinklerSimilarity(item.title, cand.titleRu)
                val scoreEn = item.originalTitle?.let { orig ->
                    maxOf(
                        cand.titleEn?.let { TitleNormalizer.jaroWinklerSimilarity(orig, it) } ?: 0.0,
                        cand.titleRomaji?.let { TitleNormalizer.jaroWinklerSimilarity(orig, it) } ?: 0.0,
                    )
                } ?: maxOf(
                    cand.titleEn?.let { TitleNormalizer.jaroWinklerSimilarity(item.title, it) } ?: 0.0,
                    cand.titleRomaji?.let { TitleNormalizer.jaroWinklerSimilarity(item.title, it) } ?: 0.0,
                )
                cand to maxOf(scoreRu, scoreEn)
            }
            .maxByOrNull { it.second }

    private fun AnimeEntity.toBriefAnime(): Anime = Anime(
        id = id,
        shikimoriId = shikimoriId,
        malId = malId,
        anilistId = anilistId,
        anilibertyId = anilibertyId,
        titleRu = titleRu,
        titleEn = titleEn,
        titleRomaji = titleRomaji,
        posterUrl = posterUrl,
        year = year,
    )

    companion object {
        internal fun parseAnixartJson(json: Json, rawJson: String): List<AnixartRawItem> {
            val root = json.parseToJsonElement(rawJson)
            val result = mutableListOf<AnixartRawItem>()

            when (root) {
                is JsonArray -> parseArray(root, defaultStatus = null, out = result)
                is JsonObject -> {
                    // Поддерживаем ключи списков по статусам: watching/planned/completed/hold_on/dropped/bookmarks/lists
                    val statusKeys = mapOf(
                        "watching" to WatchStatus.WATCHING,
                        "planned" to WatchStatus.PLANNED,
                        "plan_to_watch" to WatchStatus.PLANNED,
                        "completed" to WatchStatus.COMPLETED,
                        "hold_on" to WatchStatus.ON_HOLD,
                        "on_hold" to WatchStatus.ON_HOLD,
                        "dropped" to WatchStatus.DROPPED,
                    )
                    var foundSection = false
                    for ((key, status) in statusKeys) {
                        val arr = root[key] as? JsonArray ?: continue
                        foundSection = true
                        parseArray(arr, defaultStatus = status, out = result)
                    }
                    (root["bookmarks"] as? JsonArray ?: root["items"] as? JsonArray ?: root["anime_list"] as? JsonArray)?.let {
                        foundSection = true
                        parseArray(it, defaultStatus = null, out = result)
                    }
                    (root["lists"] as? JsonObject)?.let { nested ->
                        foundSection = true
                        for ((key, value) in nested) {
                            val arr = value as? JsonArray ?: continue
                            parseArray(arr, defaultStatus = mapStatusString(key), out = result)
                        }
                    }
                    if (!foundSection) {
                        parseSingleObject(root, defaultStatus = null)?.let { result += it }
                    }
                }
                else -> Unit
            }
            return result.distinctBy { "${it.title.lowercase()}|${it.status}" }
        }

        private fun parseArray(
            array: JsonArray,
            defaultStatus: WatchStatus?,
            out: MutableList<AnixartRawItem>,
        ) {
            for (el in array) {
                val obj = el as? JsonObject ?: continue
                parseSingleObject(obj, defaultStatus)?.let { out += it }
            }
        }

        private fun parseSingleObject(
            obj: JsonObject,
            defaultStatus: WatchStatus?,
        ): AnixartRawItem? {
            val releaseObj = obj["release"] as? JsonObject ?: obj
            val title = releaseObj.str("title_ru")
                ?: releaseObj.str("title")
                ?: releaseObj.str("name")
                ?: releaseObj.str("russian")
                ?: releaseObj.str("title_original")
                ?: return null
            val original = releaseObj.str("title_original")
                ?: releaseObj.str("original_title")
                ?: releaseObj.str("title_en")
                ?: releaseObj.str("english")
            // Сначала проверяем явные пользовательские статусы списка, а `status` принимаем только если это
            // известный WatchStatus (игнорируя статусы релиза вроде "released"/"ongoing"/"announced").
            val explicitListStatus = obj.str("profile_list_status")?.let(::mapStatusStringOrNull)
                ?: obj.int("profile_list_status")?.let { anixartStatusCodeOrNull(it) }
                ?: obj.str("list_status")?.let(::mapStatusStringOrNull)
                ?: obj.str("bookmark_status")?.let(::mapStatusStringOrNull)
                ?: obj.str("user_status")?.let(::mapStatusStringOrNull)
                ?: obj.str("status")?.let(::mapStatusStringOrNull)
            val status = explicitListStatus ?: defaultStatus ?: WatchStatus.PLANNED
            // Предпочитаем явный счётчик просмотренных серий перед общим `episodes` релиза.
            val episodes = obj.int("watched_episodes")
                ?: obj.int("episodes_watched")
                ?: obj.int("episodes")
                ?: 0
            val rawScore = obj.int("score") ?: obj.int("my_vote") ?: obj.int("grade") ?: 0
            // В Anixart оценки часто в 5-балльной шкале (1..5) → аккуратно приводим к 10-балльной (2..10), если <= 5.
            val normalizedScore = when {
                rawScore in 1..5 && (obj["my_vote"] != null || obj["grade"] != null) -> rawScore * 2
                else -> rawScore.coerceIn(0, 10)
            }
            return AnixartRawItem(
                title = title.trim(),
                originalTitle = original?.trim()?.takeIf { it.isNotEmpty() },
                status = status,
                episodesWatched = episodes.coerceAtLeast(0),
                score = normalizedScore,
                malId = releaseObj.long("mal_id") ?: obj.long("mal_id"),
                shikimoriId = releaseObj.long("shikimori_id") ?: obj.long("shikimori_id") ?: obj.long("target_id"),
            )
        }

        private fun anixartStatusCodeOrNull(code: Int): WatchStatus? = when (code) {
            1 -> WatchStatus.WATCHING
            2 -> WatchStatus.PLANNED
            3 -> WatchStatus.COMPLETED
            4 -> WatchStatus.ON_HOLD
            5 -> WatchStatus.DROPPED
            else -> null
        }

        internal fun mapStatusStringOrNull(raw: String): WatchStatus? = when (raw.lowercase().trim()) {
            "watching", "смотрю", "rewatching", "current", "1" -> WatchStatus.WATCHING
            "planned", "plan_to_watch", "planning", "в планах", "запланировано", "2" -> WatchStatus.PLANNED
            "completed", "просмотрено", "3" -> WatchStatus.COMPLETED
            "hold_on", "on_hold", "paused", "отложено", "4" -> WatchStatus.ON_HOLD
            "dropped", "брошено", "5" -> WatchStatus.DROPPED
            else -> null
        }

        internal fun mapStatusString(raw: String): WatchStatus =
            mapStatusStringOrNull(raw) ?: WatchStatus.PLANNED

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

        private fun JsonObject.int(key: String): Int? =
            (this[key] as? JsonPrimitive)?.intOrNull

        private fun JsonObject.long(key: String): Long? =
            (this[key] as? JsonPrimitive)?.longOrNull
    }
}

