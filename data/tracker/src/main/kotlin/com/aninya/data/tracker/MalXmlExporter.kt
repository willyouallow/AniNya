package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import javax.inject.Inject

data class MalXmlEntry(
    val malId: Long,
    val title: String,
    val totalEpisodes: Int,
    val watchedEpisodes: Int,
    val score: Int,
    val status: WatchStatus,
)

data class MalXmlExportSummary(
    val exportedCount: Int,
    val skippedWithoutMalId: Int,
)

data class MalXmlImportSummary(
    val totalParsed: Int,
    val importedCount: Int,
)

/**
 * Экспорт и импорт стандартного формата **MyAnimeList XML** (`myanimelist.xml` / `.xml.gz`).
 * Файл совместим с MyAnimeList, AniList, Shikimori, Kitsu и Simkl.
 */
class MalXmlExporter @Inject constructor(
    private val libraryDao: LibraryDao,
    private val animeDao: AnimeDao,
    private val catalogRepository: CatalogRepository,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun exportToStream(
        output: OutputStream,
        username: String = "AniNyaUser",
    ): AppResult<MalXmlExportSummary> = withContext(ioDispatcher) {
        try {
            val entries = libraryDao.getAll()
            val animeById = entries.map { it.animeId }
                .distinct()
                .chunked(400)
                .flatMap { animeDao.getByIds(it) }
                .associateBy { it.id }
            val byMalId = LinkedHashMap<Long, MalXmlEntry>()
            var skipped = 0
            for (entry in entries) {
                val anime = animeById[entry.animeId]
                val malId = anime?.malId
                if (anime == null || malId == null || malId <= 0L) {
                    skipped++
                    continue
                }
                val candidate = MalXmlEntry(
                    malId = malId,
                    title = anime.titleEn?.takeIf { it.isNotBlank() }
                        ?: anime.titleRomaji?.takeIf { it.isNotBlank() }
                        ?: anime.titleRu,
                    totalEpisodes = anime.episodesTotal ?: 0,
                    watchedEpisodes = entry.watchedEpisodesCount.coerceAtLeast(0),
                    score = entry.score.coerceIn(0, 10),
                    status = entry.status,
                )
                val prev = byMalId[malId]
                if (prev == null || candidate.watchedEpisodes > prev.watchedEpisodes) {
                    byMalId[malId] = candidate
                }
            }
            val xmlEntries = byMalId.values.toList()
            val xmlText = generateXml(xmlEntries, username)
            output.write(xmlText.toByteArray(Charsets.UTF_8))
            output.flush()
            AppResult.Success(MalXmlExportSummary(exportedCount = xmlEntries.size, skippedWithoutMalId = skipped))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Throwable) {
            AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_could_not_export_mal_xml, e.message), e))
        }
    }

    suspend fun importFromBytes(rawBytes: ByteArray): AppResult<MalXmlImportSummary> = withContext(ioDispatcher) {
        try {
            val xmlText = decodeXmlOrGzip(rawBytes)
            val parsed = parseXml(xmlText)
            if (parsed.isEmpty()) {
                error(appText(TextRes.string.aninya_no_anime_entries_in_the_file))
            }
            val titles = catalogRepository.cacheAnimeList(
                parsed.map {
                    com.aninya.core.model.Anime(
                        id = "mal:${it.malId}", malId = it.malId, titleRu = it.title,
                        episodesTotal = it.totalEpisodes.takeIf { count -> count > 0 },
                    )
                },
                metadataOnly = true,
            )
            var imported = 0
            for ((index, item) in parsed.withIndex()) {
                val localId = titles[index].id
                val existing = libraryDao.getEntry(localId)
                // Для уже существующих тайтлов не перетираем более новый локальный статус устаревшим XML,
                // но сохраняем max(local, xml) по просмотренным сериям и заполняем пустую оценку.
                val merged = ShikimoriSyncRepository.mergeEntry(
                    animeId = localId,
                    local = existing,
                    remoteStatus = item.status,
                    remoteEpisodes = item.watchedEpisodes,
                    remoteScore = item.score,
                    remoteUpdatedAtMs = if (existing == null) System.currentTimeMillis() else 0L,
                )
                libraryDao.upsert(merged)
                imported++
            }
            AppResult.Success(MalXmlImportSummary(totalParsed = parsed.size, importedCount = imported))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Throwable) {
            AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_import_mal_xml, e.message), e))
        }
    }

    companion object {
        const val DEFAULT_FILENAME = "aninya_mal_export.xml"

        private val ANIME_BLOCK_REGEX = Regex("<anime>(.*?)</anime>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

        internal fun generateXml(
            entries: List<MalXmlEntry>,
            username: String = "AniNyaUser",
        ): String {
            val watching = entries.count { it.status == WatchStatus.WATCHING }
            val completed = entries.count { it.status == WatchStatus.COMPLETED }
            val onHold = entries.count { it.status == WatchStatus.ON_HOLD }
            val dropped = entries.count { it.status == WatchStatus.DROPPED }
            val planned = entries.count { it.status == WatchStatus.PLANNED }

            return buildString {
                appendLine("""<?xml version="1.0" encoding="UTF-8" ?>""")
                appendLine("<myanimelist>")
                appendLine("  <myinfo>")
                appendLine("    <user_id>0</user_id>")
                appendLine("    <user_name>${escapeXml(username)}</user_name>")
                appendLine("    <user_export_type>1</user_export_type>")
                appendLine("    <user_total_anime>${entries.size}</user_total_anime>")
                appendLine("    <user_total_watching>$watching</user_total_watching>")
                appendLine("    <user_total_completed>$completed</user_total_completed>")
                appendLine("    <user_total_onhold>$onHold</user_total_onhold>")
                appendLine("    <user_total_dropped>$dropped</user_total_dropped>")
                appendLine("    <user_total_plantowatch>$planned</user_total_plantowatch>")
                appendLine("  </myinfo>")
                entries.forEach { e ->
                    val safeTitle = e.title.replace("]]>", "]]]]><![CDATA[>")
                    appendLine("  <anime>")
                    appendLine("    <series_animedb_id>${e.malId}</series_animedb_id>")
                    appendLine("    <series_title><![CDATA[$safeTitle]]></series_title>")
                    appendLine("    <series_episodes>${e.totalEpisodes}</series_episodes>")
                    appendLine("    <my_watched_episodes>${e.watchedEpisodes}</my_watched_episodes>")
                    appendLine("    <my_score>${e.score}</my_score>")
                    appendLine("    <my_status>${e.status.toMalXmlStatus()}</my_status>")
                    appendLine("    <update_on_import>1</update_on_import>")
                    appendLine("  </anime>")
                }
                appendLine("</myanimelist>")
            }
        }

        internal fun parseXml(xml: String): List<MalXmlEntry> {
            return ANIME_BLOCK_REGEX.findAll(xml).mapNotNull { match ->
                val block = match.groupValues[1]
                val malId = extractTag(block, "series_animedb_id")?.toLongOrNull() ?: return@mapNotNull null
                if (malId <= 0L) return@mapNotNull null
                val title = extractTag(block, "series_title").orEmpty().ifBlank { "Anime #$malId" }
                val totalEp = extractTag(block, "series_episodes")?.toIntOrNull() ?: 0
                val watchedEp = extractTag(block, "my_watched_episodes")?.toIntOrNull() ?: 0
                val score = extractTag(block, "my_score")?.toIntOrNull() ?: 0
                val status = extractTag(block, "my_status").fromMalXmlStatus()
                MalXmlEntry(
                    malId = malId,
                    title = title,
                    totalEpisodes = totalEp.coerceAtLeast(0),
                    watchedEpisodes = watchedEp.coerceAtLeast(0),
                    score = score.coerceIn(0, 10),
                    status = status,
                )
            }.toList()
        }

        private fun decodeXmlOrGzip(bytes: ByteArray): String {
            val isGzip = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
            return if (isGzip) {
                GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                bytes.toString(Charsets.UTF_8)
            }
        }

        private fun extractTag(block: String, tag: String): String? {
            val regex = Regex("<$tag>(.*?)</$tag>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            val raw = regex.find(block)?.groupValues?.getOrNull(1)?.trim() ?: return null
            val stripped = if (raw.startsWith("<![CDATA[") && raw.endsWith("]]>")) {
                raw.removePrefix("<![CDATA[")
                    .removeSuffix("]]>")
                    .replace("]]]]><![CDATA[>", "]]>")
            } else {
                unescapeXml(raw)
            }
            return stripped.trim()
        }

        private fun escapeXml(input: String): String = input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

        private fun unescapeXml(input: String): String = input
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")

        private fun WatchStatus.toMalXmlStatus(): String = when (this) {
            WatchStatus.WATCHING -> "Watching"
            WatchStatus.COMPLETED -> "Completed"
            WatchStatus.ON_HOLD -> "On-Hold"
            WatchStatus.DROPPED -> "Dropped"
            WatchStatus.PLANNED -> "Plan to Watch"
        }

        private fun String?.fromMalXmlStatus(): WatchStatus = when (this?.trim()?.lowercase()) {
            "watching", "current" -> WatchStatus.WATCHING
            "completed" -> WatchStatus.COMPLETED
            "on-hold", "on_hold", "paused" -> WatchStatus.ON_HOLD
            "dropped" -> WatchStatus.DROPPED
            "plan to watch", "plan_to_watch", "planning" -> WatchStatus.PLANNED
            else -> WatchStatus.PLANNED
        }
    }
}
