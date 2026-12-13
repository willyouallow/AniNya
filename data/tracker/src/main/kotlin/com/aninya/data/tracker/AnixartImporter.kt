package com.aninya.data.tracker

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.common.TitleNormalizer
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.model.Anime
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import javax.inject.Inject
import javax.inject.Singleton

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
 * - Сопоставляет тайтлы с локальной базой Room и каталогом AniLiberty через Jaro-Winkler.
 * - Позволяет показать превью совпадений до записи в Room и опционально поставить в очередь Shikimori Sync.
 */
@Singleton
class AnixartImporter @Inject constructor(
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
            .getOrElse { return@withContext AppResult.Error(AppError.Parsing("Не удалось прочитать JSON Anixart: ${it.message}", it)) }

        if (parsed.isEmpty()) {
            return@withContext AppResult.Error(AppError.Parsing("В JSON не найдено ни одного тайтла Anixart"))
        }

        val cachedByShiki = animeDao.getAll().mapNotNull { e -> e.shikimoriId?.let { it to e } }.toMap()
        val matched = mutableListOf<AnixartMatchedItem>()
        val unmatched = mutableListOf<AnixartRawItem>()

        parsed.forEachIndexed { idx, item ->
            onProgress(idx + 1, parsed.size)

            val localShiki = item.shikimoriId?.let { cachedByShiki[it] }
            if (localShiki != null) {
                matched += AnixartMatchedItem(
                    raw = item,
                    anime = Anime(
                        id = localShiki.id,
                        shikimoriId = localShiki.shikimoriId,
                        malId = localShiki.malId,
                        anilibertyId = localShiki.anilibertyId,
                        titleRu = localShiki.titleRu,
                        titleEn = localShiki.titleEn,
                        titleRomaji = localShiki.titleRomaji,
                        posterUrl = localShiki.posterUrl,
                        year = localShiki.year,
                    ),
                    confidence = 1.0,
                )
                return@forEachIndexed
            }

            val query = item.title.ifBlank { item.originalTitle.orEmpty() }
            val candidates = (catalogRepository.search(query) as? AppResult.Success)?.data.orEmpty()
            val best = candidates
                .map { cand ->
                    val scoreRu = TitleNormalizer.jaroWinklerSimilarity(item.title, cand.titleRu)
                    val scoreEn = item.originalTitle?.let { orig ->
                        maxOf(
                            cand.titleEn?.let { TitleNormalizer.jaroWinklerSimilarity(orig, it) } ?: 0.0,
                            cand.titleRomaji?.let { TitleNormalizer.jaroWinklerSimilarity(orig, it) } ?: 0.0,
                        )
                    } ?: 0.0
                    cand to maxOf(scoreRu, scoreEn)
                }
                .maxByOrNull { it.second }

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
        val now = System.currentTimeMillis()
        var imported = 0
        for (item in preview.matched) {
            val existing = libraryDao.getEntry(item.anime.id)
            libraryDao.upsert(
                LibraryEntryEntity(
                    animeId = item.anime.id,
                    status = item.raw.status,
                    score = if (item.raw.score > 0) item.raw.score.coerceIn(1, 10) else existing?.score ?: 0,
                    watchedEpisodesCount = maxOf(existing?.watchedEpisodesCount ?: 0, item.raw.episodesWatched),
                    preferredProviderId = existing?.preferredProviderId ?: "aniliberty",
                    preferredVoiceover = existing?.preferredVoiceover ?: "AniLiberty",
                    updatedAt = now,
                ),
            )
            if (alsoSyncShikimori) {
                shikimoriSyncRepository.enqueueRateUpsert(
                    animeId = item.anime.id,
                    shikimoriId = item.anime.shikimoriId ?: item.raw.shikimoriId,
                    status = item.raw.status,
                    episodes = item.raw.episodesWatched,
                    score = item.raw.score,
                )
            }
            imported++
        }
        imported
    }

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
            val rawStatus = obj.str("status")
                ?: obj.str("profile_list_status")
                ?: obj.int("profile_list_status")?.let { anixartStatusCode(it) }
            val status = rawStatus?.let(::mapStatusString) ?: defaultStatus ?: WatchStatus.PLANNED
            val episodes = obj.int("episodes")
                ?: obj.int("watched_episodes")
                ?: obj.int("episodes_watched")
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

        private fun anixartStatusCode(code: Int): String = when (code) {
            1 -> "watching"
            2 -> "planned"
            3 -> "completed"
            4 -> "on_hold"
            5 -> "dropped"
            else -> "planned"
        }

        internal fun mapStatusString(raw: String): WatchStatus = when (raw.lowercase().trim()) {
            "watching", "смотрю", "rewatching", "1" -> WatchStatus.WATCHING
            "planned", "plan_to_watch", "в планах", "запланировано", "2" -> WatchStatus.PLANNED
            "completed", "просмотрено", "3" -> WatchStatus.COMPLETED
            "hold_on", "on_hold", "отложено", "4" -> WatchStatus.ON_HOLD
            "dropped", "брошено", "5" -> WatchStatus.DROPPED
            else -> WatchStatus.PLANNED
        }

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

        private fun JsonObject.int(key: String): Int? =
            (this[key] as? JsonPrimitive)?.intOrNull

        private fun JsonObject.long(key: String): Long? =
            (this[key] as? JsonPrimitive)?.longOrNull
    }
}
