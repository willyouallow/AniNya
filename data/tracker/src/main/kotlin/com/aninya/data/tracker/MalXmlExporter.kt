package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import android.util.Xml
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton
import javax.xml.parsers.SAXParserFactory

data class MalXmlEntry(
    val malId: Long,
    val title: String,
    val totalEpisodes: Int,
    val watchedEpisodes: Int,
    val score: Int,
    val status: WatchStatus,
    val rewatchCount: Int = 0,
    val userNote: String? = null,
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
 * Использует потоковый `XmlPullParser`, поддерживает `my_times_watched` (`rewatchCount`) и `my_comments` (`userNote`).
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
            val animeById = animeDao.getByIds(entries.map { it.animeId }.distinct())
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
                    rewatchCount = entry.rewatchCount.coerceAtLeast(0),
                    userNote = entry.userNote?.takeIf { it.isNotBlank() },
                )
                val prev = byMalId[malId]
                if (prev == null || candidate.watchedEpisodes > prev.watchedEpisodes) {
                    byMalId[malId] = candidate
                }
            }
            val xmlEntries = byMalId.values.toList()
            val xmlText = generateXml(xmlEntries, username)
            output.write(xmlText.toByteArray(StandardCharsets.UTF_8))
            output.flush()
            AppResult.Success(MalXmlExportSummary(exportedCount = xmlEntries.size, skippedWithoutMalId = skipped))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Throwable) {
            AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_could_not_export_mal_xml, e.message), e))
        }
    }

    suspend fun importFromBytes(rawBytes: ByteArray): AppResult<MalXmlImportSummary> =
        importFromStream(ByteArrayInputStream(rawBytes))

    suspend fun importFromStream(input: InputStream): AppResult<MalXmlImportSummary> = withContext(ioDispatcher) {
        try {
            val xmlText = decodeXmlOrGzipStream(input)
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
                // но сохраняем max(local, xml) по сериям/пересмотрам и заполняем пустую оценку/заметку.
                val merged = ShikimoriSyncRepository.mergeEntry(
                    animeId = localId,
                    local = existing,
                    remoteStatus = item.status,
                    remoteEpisodes = item.watchedEpisodes,
                    remoteScore = item.score,
                    remoteUpdatedAtMs = if (existing == null) System.currentTimeMillis() else 0L,
                    remoteRewatchCount = item.rewatchCount,
                    remoteUserNote = item.userNote,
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
        private const val MAX_XML_BYTES = 50L * 1024L * 1024L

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
                    val safeTitle = escapeCdata(e.title)
                    val safeComments = escapeCdata(e.userNote.orEmpty())
                    appendLine("  <anime>")
                    appendLine("    <series_animedb_id>${e.malId}</series_animedb_id>")
                    appendLine("    <series_title><![CDATA[$safeTitle]]></series_title>")
                    appendLine("    <series_episodes>${e.totalEpisodes}</series_episodes>")
                    appendLine("    <my_watched_episodes>${e.watchedEpisodes}</my_watched_episodes>")
                    appendLine("    <my_score>${e.score}</my_score>")
                    appendLine("    <my_status>${e.status.toMalXmlStatus()}</my_status>")
                    appendLine("    <my_times_watched>${e.rewatchCount.coerceAtLeast(0)}</my_times_watched>")
                    appendLine("    <my_comments><![CDATA[$safeComments]]></my_comments>")
                    appendLine("    <update_on_import>1</update_on_import>")
                    appendLine("  </anime>")
                }
                appendLine("</myanimelist>")
            }
        }

        internal fun parseXml(xml: String): List<MalXmlEntry> {
            val androidParser = runCatching { Xml.newPullParser() }.getOrNull()
            return if (androidParser != null) {
                parseWithXmlPullParser(androidParser, xml)
            } else {
                parseWithSaxFallback(xml)
            }
        }

        private fun parseWithXmlPullParser(parser: XmlPullParser, xml: String): List<MalXmlEntry> {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(xml))

            val results = mutableListOf<MalXmlEntry>()
            var inAnime = false
            var currentTag: String? = null
            val textBuf = StringBuilder()

            var malId: Long? = null
            var title: String? = null
            var totalEp = 0
            var watchedEp = 0
            var score = 0
            var status: WatchStatus = WatchStatus.PLANNED
            var rewatchCount = 0
            var comments: String? = null

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name?.lowercase().orEmpty()
                        if (tag == "anime") {
                            inAnime = true
                            malId = null
                            title = null
                            totalEp = 0
                            watchedEp = 0
                            score = 0
                            status = WatchStatus.PLANNED
                            rewatchCount = 0
                            comments = null
                        } else if (inAnime) {
                            currentTag = tag
                            textBuf.setLength(0)
                        }
                    }
                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> {
                        if (inAnime && currentTag != null) {
                            textBuf.append(parser.text.orEmpty())
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name?.lowercase().orEmpty()
                        if (tag == "anime" && inAnime) {
                            val id = malId
                            if (id != null && id > 0L) {
                                results += MalXmlEntry(
                                    malId = id,
                                    title = title.orEmpty().ifBlank { "Anime #$id" },
                                    totalEpisodes = totalEp.coerceAtLeast(0),
                                    watchedEpisodes = watchedEp.coerceAtLeast(0),
                                    score = score.coerceIn(0, 10),
                                    status = status,
                                    rewatchCount = rewatchCount.coerceAtLeast(0),
                                    userNote = comments?.takeIf { it.isNotBlank() },
                                )
                            }
                            inAnime = false
                            currentTag = null
                        } else if (inAnime && currentTag == tag) {
                            val value = textBuf.toString().trim()
                            when (tag) {
                                "series_animedb_id" -> malId = value.toLongOrNull()
                                "series_title" -> title = value
                                "series_episodes" -> totalEp = value.toIntOrNull() ?: 0
                                "my_watched_episodes" -> watchedEp = value.toIntOrNull() ?: 0
                                "my_score" -> score = value.toIntOrNull() ?: 0
                                "my_status" -> status = value.fromMalXmlStatus()
                                "my_times_watched" -> rewatchCount = value.toIntOrNull() ?: 0
                                "my_comments" -> comments = value
                            }
                            currentTag = null
                        }
                    }
                }
                eventType = parser.next()
            }
            return results
        }

        private fun parseWithSaxFallback(xml: String): List<MalXmlEntry> {
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            val results = mutableListOf<MalXmlEntry>()
            val handler = object : DefaultHandler() {
                private var inAnime = false
                private var currentTag: String? = null
                private val textBuf = StringBuilder()

                private var malId: Long? = null
                private var title: String? = null
                private var totalEp = 0
                private var watchedEp = 0
                private var score = 0
                private var status: WatchStatus = WatchStatus.PLANNED
                private var rewatchCount = 0
                private var comments: String? = null

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                    val tag = qName?.lowercase().orEmpty()
                    if (tag == "anime") {
                        inAnime = true
                        malId = null
                        title = null
                        totalEp = 0
                        watchedEp = 0
                        score = 0
                        status = WatchStatus.PLANNED
                        rewatchCount = 0
                        comments = null
                    } else if (inAnime) {
                        currentTag = tag
                        textBuf.setLength(0)
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inAnime && currentTag != null) {
                        textBuf.append(ch, start, length)
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val tag = qName?.lowercase().orEmpty()
                    if (tag == "anime" && inAnime) {
                        val id = malId
                        if (id != null && id > 0L) {
                            results += MalXmlEntry(
                                malId = id,
                                title = title.orEmpty().ifBlank { "Anime #$id" },
                                totalEpisodes = totalEp.coerceAtLeast(0),
                                watchedEpisodes = watchedEp.coerceAtLeast(0),
                                score = score.coerceIn(0, 10),
                                status = status,
                                rewatchCount = rewatchCount.coerceAtLeast(0),
                                userNote = comments?.takeIf { it.isNotBlank() },
                            )
                        }
                        inAnime = false
                        currentTag = null
                    } else if (inAnime && currentTag == tag) {
                        val value = textBuf.toString().trim()
                        when (tag) {
                            "series_animedb_id" -> malId = value.toLongOrNull()
                            "series_title" -> title = value
                            "series_episodes" -> totalEp = value.toIntOrNull() ?: 0
                            "my_watched_episodes" -> watchedEp = value.toIntOrNull() ?: 0
                            "my_score" -> score = value.toIntOrNull() ?: 0
                            "my_status" -> status = value.fromMalXmlStatus()
                            "my_times_watched" -> rewatchCount = value.toIntOrNull() ?: 0
                            "my_comments" -> comments = value
                        }
                        currentTag = null
                    }
                }
            }
            factory.newSAXParser().parse(ByteArrayInputStream(xml.toByteArray(StandardCharsets.UTF_8)), handler)
            return results
        }

        private fun decodeXmlOrGzipStream(input: InputStream): String {
            val pushback = PushbackInputStream(input, 2)
            val header = ByteArray(2)
            val headerRead = pushback.read(header)
            if (headerRead > 0) {
                pushback.unread(header, 0, headerRead)
            }
            val isGzip = headerRead == 2 && header[0] == 0x1f.toByte() && header[1] == 0x8b.toByte()
            val decodedStream: InputStream = if (isGzip) GZIPInputStream(pushback) else pushback
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0L
            decodedStream.use { stream ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_XML_BYTES) {
                        throw IllegalArgumentException("Размер XML-файла превышает лимит 50 МБ")
                    }
                    out.write(buffer, 0, read)
                }
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }

        private fun escapeCdata(input: String): String =
            input.replace("]]>", "]]]]><![CDATA[>")

        private fun escapeXml(input: String): String = input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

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

