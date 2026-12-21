package com.aninya.data.catalog

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.aninya.core.common.AppDiagnosticsLog
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.dao.SourceMappingDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.database.entity.SourceTitleMappingEntity
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.Episode
import com.aninya.core.model.MediaTrack
import com.aninya.core.model.VideoStream
import com.aninya.core.model.WatchStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class LocalMediaFile(
    val documentUri: String,
    val displayName: String,
    val folderHint: String = "",
    val sizeBytes: Long = 0L,
)

data class LocalFolderSeriesScan(
    val folderName: String,
    val episodes: List<Episode>,
    val streamsByEpisode: Map<Int, List<VideoStream>>,
)

/**
 * Локальная медиатека SAF: позволяет открыть папку с MKV/MP4 сериалом (плюс соседние `.ass`/`.srt`/`.mka`),
 * автоматически распознать номера серий, зарегистрировать сериал в Библиотеке и смотреть с прогрессом и Anime4K.
 */
@Singleton
class LocalFolderMediaManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val sourceMappingDao: SourceMappingDao,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    /**
     * Регистрирует выбранную пользователем SAF-папку (`ACTION_OPEN_DOCUMENT_TREE`) как локальный сериал
     * и возвращает его `animeId` (`local_folder:<hash>`).
     */
    suspend fun importLocalFolderSeries(treeUri: Uri): AppResult<String> = withContext(ioDispatcher) {
        try {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val scan = scanTreeUri(treeUri)
            if (scan.episodes.isEmpty()) {
                return@withContext AppResult.Error(
                    AppError.Parsing("В выбранной папке «${scan.folderName}» не найдено видеофайлов (.mkv, .mp4, .webm, .avi)"),
                )
            }
            val treeStr = treeUri.toString()
            val animeId = "$LOCAL_FOLDER_PREFIX${shortHash(treeStr)}"
            val existing = animeDao.getById(animeId)
            val now = System.currentTimeMillis()
            val entity = AnimeEntity(
                id = animeId,
                shikimoriId = existing?.shikimoriId,
                malId = existing?.malId,
                anilistId = existing?.anilistId,
                anilibertyId = existing?.anilibertyId,
                titleRu = scan.folderName,
                titleEn = existing?.titleEn,
                titleRomaji = existing?.titleRomaji,
                description = existing?.description
                    ?: "Локальный сериал из папки устройства (${scan.episodes.size} сер.). Поддерживает прогресс, внешние субтитры, озвучки и Anime4K.",
                posterUrl = existing?.posterUrl,
                bannerUrl = existing?.bannerUrl,
                episodesTotal = scan.episodes.size,
                episodesAired = scan.episodes.size,
                status = AnimeStatus.RELEASED,
                kind = AnimeKind.TV,
                year = existing?.year,
                score = existing?.score,
                genresJson = existing?.genresJson ?: "[\"Локальная папка\"]",
                synonymsJson = existing?.synonymsJson ?: "[]",
                seedColorArgb = existing?.seedColorArgb,
                updatedAt = now,
            )
            animeDao.upsert(entity)
            sourceMappingDao.upsert(
                SourceTitleMappingEntity(
                    animeId = animeId,
                    providerId = LOCAL_FOLDER_PROVIDER_ID,
                    remoteUrl = treeStr,
                    remoteTitle = scan.folderName,
                    isManualOverride = true,
                    matchedAt = now,
                ),
            )
            val existingLib = libraryDao.getEntry(animeId)
            if (existingLib == null) {
                libraryDao.upsert(
                    LibraryEntryEntity(
                        animeId = animeId,
                        status = WatchStatus.WATCHING,
                        preferredProviderId = LOCAL_FOLDER_PROVIDER_ID,
                        preferredVoiceover = LOCAL_VOICEOVER_LABEL,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            }
            AppResult.Success(animeId)
        } catch (e: Throwable) {
            AppDiagnosticsLog.error("LocalFolder", "Failed to import folder $treeUri", e)
            AppResult.Error(AppError.Unknown("Не удалось открыть папку: ${e.message}", e))
        }
    }

    suspend fun loadLocalFolderBundle(animeId: String): AppResult<LocalFolderSeriesScan> = withContext(ioDispatcher) {
        val mapping = sourceMappingDao.getMapping(animeId, LOCAL_FOLDER_PROVIDER_ID)
            ?: return@withContext AppResult.Error(AppError.Unknown("Путь к локальной папке не найден"))
        val treeUri = runCatching { Uri.parse(mapping.remoteUrl) }.getOrNull()
            ?: return@withContext AppResult.Error(AppError.Parsing("Некорректный URI папки"))
        try {
            val scan = scanTreeUri(treeUri, animeIdOverride = animeId)
            if (scan.episodes.isEmpty()) {
                return@withContext AppResult.Error(
                    AppError.Unknown("Нет доступа к файлам папки или видеофайлы были удалены. Откройте папку заново."),
                )
            }
            AppResult.Success(scan)
        } catch (e: SecurityException) {
            AppResult.Error(AppError.Unauthorized("Потерян доступ к локальной папке — выберите её снова в Библиотеке"))
        } catch (e: Throwable) {
            AppResult.Error(AppError.Unknown("Ошибка чтения локальной папки: ${e.message}", e))
        }
    }

    private fun scanTreeUri(treeUri: Uri, animeIdOverride: String? = null): LocalFolderSeriesScan {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val folderName = queryDisplayName(rootDocUri)
            ?: rootDocId.substringAfterLast('/').substringAfterLast(':').ifBlank { "Локальный сериал" }

        val videos = mutableListOf<LocalMediaFile>()
        val subtitles = mutableListOf<LocalMediaFile>()
        val audios = mutableListOf<LocalMediaFile>()

        collectChildren(
            treeUri = treeUri,
            parentDocId = rootDocId,
            folderHint = "",
            depth = 0,
            videos = videos,
            subtitles = subtitles,
            audios = audios,
        )

        val animeId = animeIdOverride ?: "$LOCAL_FOLDER_PREFIX${shortHash(treeUri.toString())}"
        return buildSeriesScan(
            animeId = animeId,
            folderName = folderName,
            videoFiles = videos,
            subtitleFiles = subtitles,
            audioFiles = audios,
        )
    }

    private fun collectChildren(
        treeUri: Uri,
        parentDocId: String,
        folderHint: String,
        depth: Int,
        videos: MutableList<LocalMediaFile>,
        subtitles: MutableList<LocalMediaFile>,
        audios: MutableList<LocalMediaFile>,
    ) {
        if (depth > 2) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)?.trim().orEmpty()
                if (name.isBlank() || name.startsWith(".")) continue
                val mime = (if (mimeIdx >= 0) cursor.getString(mimeIdx) else null).orEmpty()
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val lower = name.lowercase()
                    val isSidecarDir = depth == 0 || SIDECAR_FOLDER_HINTS.any { lower.contains(it) }
                    if (isSidecarDir) {
                        collectChildren(
                            treeUri = treeUri,
                            parentDocId = docId,
                            folderHint = name,
                            depth = depth + 1,
                            videos = videos,
                            subtitles = subtitles,
                            audios = audios,
                        )
                    }
                    continue
                }

                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
                val lower = name.lowercase()
                val item = LocalMediaFile(
                    documentUri = docUri,
                    displayName = name,
                    folderHint = folderHint,
                    sizeBytes = size,
                )
                when {
                    VIDEO_EXTS.any { lower.endsWith(it) } -> videos += item
                    SUBTITLE_EXTS.any { lower.endsWith(it) } -> subtitles += item
                    AUDIO_EXTS.any { lower.endsWith(it) } -> audios += item
                }
            }
        }
    }

    private fun queryDisplayName(docUri: Uri): String? = runCatching {
        context.contentResolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.trim()?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    companion object {
        const val LOCAL_FOLDER_PREFIX = "local_folder:"
        const val LOCAL_FOLDER_PROVIDER_ID = "local_folder"
        const val LOCAL_VOICEOVER_LABEL = "Локальная папка"

        private val VIDEO_EXTS = listOf(".mkv", ".mp4", ".webm", ".avi", ".mov", ".ts", ".m4v")
        private val SUBTITLE_EXTS = listOf(".ass", ".ssa", ".srt", ".vtt")
        private val AUDIO_EXTS = listOf(".mka", ".m4a", ".ac3", ".aac", ".flac", ".ogg", ".opus", ".mp3")
        private val SIDECAR_FOLDER_HINTS = listOf("sub", "rus", "sound", "audio", "dub", "voice", "озвуч", "суб")

        private val BRACKET_TAG_REGEX = Regex("\\[[^\\]]*]|\\([^)]*\\)")
        private val RESOLUTION_REGEX = Regex("(?i)\\b(480p|720p|1080p|2160p|4k|10bit|8bit|x264|x265|hevc|avc|h264|h265)\\b")
        private val EXPLICIT_EP_REGEX = Regex("(?i)(?:s\\d{1,2}e|ep?\\.?|episode|серия|эпизод)\\s*(\\d{1,4})")
        private val STANDALONE_EP_REGEX = Regex("(?:^|[\\s._\\-])(\\d{1,4})(?:[\\s._\\-v]|$)")

        fun extractEpisodeNumber(fileName: String): Int? {
            val stem = fileName.substringBeforeLast('.')
            val cleaned = RESOLUTION_REGEX.replace(BRACKET_TAG_REGEX.replace(stem, " "), " ")
            EXPLICIT_EP_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { num ->
                if (num in 1..2000) return num
            }
            val candidates = STANDALONE_EP_REGEX.findAll(cleaned)
                .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }
                .filter { it in 1..2000 && it !in 1900..2099 }
                .toList()
            return candidates.lastOrNull()
        }

        internal fun buildSeriesScan(
            animeId: String,
            folderName: String,
            videoFiles: List<LocalMediaFile>,
            subtitleFiles: List<LocalMediaFile>,
            audioFiles: List<LocalMediaFile>,
        ): LocalFolderSeriesScan {
            val sortedVideos = videoFiles.sortedWith(
                compareBy<LocalMediaFile> { extractEpisodeNumber(it.displayName) ?: Int.MAX_VALUE }
                    .thenBy { it.displayName.lowercase() },
            )

            val usedNumbers = HashSet<Int>()
            var nextFallback = 1
            val numberedVideos = sortedVideos.map { video ->
                val parsed = extractEpisodeNumber(video.displayName)
                val number = if (parsed != null && parsed !in usedNumbers) {
                    parsed
                } else {
                    while (nextFallback in usedNumbers) nextFallback++
                    nextFallback++
                }
                usedNumbers += number
                number to video
            }.sortedBy { it.first }

            val subsByEp = subtitleFiles.groupBy { extractEpisodeNumber(it.displayName) }
            val audioByEp = audioFiles.groupBy { extractEpisodeNumber(it.displayName) }

            val episodes = mutableListOf<Episode>()
            val streamsByEp = LinkedHashMap<Int, List<VideoStream>>()

            for ((epNum, video) in numberedVideos) {
                val stem = video.displayName.substringBeforeLast('.')
                val matchedSubs = (subsByEp[epNum].orEmpty() + subtitleFiles.filter {
                    it.displayName.substringBeforeLast('.').startsWith(stem, ignoreCase = true)
                }).distinctBy { it.documentUri }
                val matchedAudio = (audioByEp[epNum].orEmpty() + audioFiles.filter {
                    it.displayName.substringBeforeLast('.').startsWith(stem, ignoreCase = true)
                }).distinctBy { it.documentUri }

                episodes += Episode(
                    animeId = animeId,
                    number = epNum,
                    title = stem,
                )
                streamsByEp[epNum] = listOf(
                    VideoStream(
                        url = video.documentUri,
                        quality = video.displayName.substringAfterLast('.', "LOCAL").uppercase(),
                        providerId = LOCAL_FOLDER_PROVIDER_ID,
                        voiceover = LOCAL_VOICEOVER_LABEL,
                        audioTrackUrls = matchedAudio.map { a ->
                            MediaTrack(
                                url = a.documentUri,
                                label = a.folderHint.takeIf { it.isNotBlank() } ?: a.displayName.substringBeforeLast('.'),
                            )
                        },
                        subtitleTrackUrls = matchedSubs.map { s ->
                            MediaTrack(
                                url = s.documentUri,
                                label = s.folderHint.takeIf { it.isNotBlank() } ?: s.displayName.substringBeforeLast('.'),
                            )
                        },
                    ),
                )
            }

            return LocalFolderSeriesScan(
                folderName = folderName,
                episodes = episodes,
                streamsByEpisode = streamsByEp,
            )
        }

        private fun shortHash(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return bytes.take(6).joinToString("") { "%02x".format(it) }
        }
    }
}
