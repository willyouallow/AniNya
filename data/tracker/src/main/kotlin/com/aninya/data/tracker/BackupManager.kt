package com.aninya.data.tracker

import androidx.room.withTransaction
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.database.AniNyaDatabase
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.CollectionDao
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.dao.SourceMappingDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.database.entity.CollectionAnimeCrossRef
import com.aninya.core.database.entity.EpisodeProgressEntity
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.database.entity.SourceTitleMappingEntity
import com.aninya.core.database.entity.UserCollectionEntity
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.NetworkSettings
import com.aninya.core.model.UserPreferences
import com.aninya.core.model.WatchStatus
import com.aninya.data.download.SmartNotifyScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class AniNyaBackupSnapshot(
    val schemaVersion: Int = 3,
    val createdAt: Long = System.currentTimeMillis(),
    val appVersion: String = "0.5.0",
    val animeCache: List<BackupAnimeDto> = emptyList(),
    val libraryEntries: List<BackupLibraryEntryDto> = emptyList(),
    val episodeProgress: List<BackupEpisodeProgressDto> = emptyList(),
    val sourceMappings: List<BackupSourceMappingDto> = emptyList(),
    val userCollections: List<BackupCollectionDto> = emptyList(),
    val collectionRefs: List<BackupCollectionRefDto> = emptyList(),
    val userPreferences: UserPreferences = UserPreferences(),
    val networkSettings: NetworkSettings? = null,
)

@Serializable
data class BackupCollectionDto(
    val id: Long,
    val name: String,
    val emoji: String = "⭐",
    val createdAt: Long = 0L,
)

@Serializable
data class BackupCollectionRefDto(
    val collectionId: Long,
    val animeId: String,
    val addedAt: Long = 0L,
)

@Serializable
data class BackupAnimeDto(
    val id: String,
    val shikimoriId: Long? = null,
    val malId: Long? = null,
    val anilistId: Long? = null,
    val anilibertyId: Long? = null,
    val titleRu: String,
    val titleEn: String? = null,
    val titleRomaji: String? = null,
    val synonymsJson: String = "[]",
    val description: String? = null,
    val posterUrl: String? = null,
    val bannerUrl: String? = null,
    val episodesTotal: Int? = null,
    val episodesAired: Int? = null,
    val status: AnimeStatus = AnimeStatus.UNKNOWN,
    val kind: AnimeKind = AnimeKind.UNKNOWN,
    val year: Int? = null,
    val score: Float? = null,
    val genresJson: String = "[]",
    val seedColorArgb: Int? = null,
    val updatedAt: Long = 0L,
)

@Serializable
data class BackupLibraryEntryDto(
    val animeId: String,
    val status: WatchStatus,
    val score: Int = 0,
    val watchedEpisodesCount: Int = 0,
    val preferredProviderId: String? = null,
    val preferredVoiceover: String? = null,
    val notifyNewEpisodes: Boolean = true,
    val lastNotifiedEpisode: Int = 0,
    val rewatchCount: Int = 0,
    val userNote: String? = null,
    val updatedAt: Long = 0L,
)

@Serializable
data class BackupEpisodeProgressDto(
    val animeId: String,
    val episodeNumber: Int,
    val positionMs: Long,
    val durationMs: Long,
    val isWatched: Boolean,
    val lastProviderId: String? = null,
    val lastVoiceover: String? = null,
    val watchedAt: Long = 0L,
)

@Serializable
data class BackupSourceMappingDto(
    val animeId: String,
    val providerId: String,
    val remoteUrl: String,
    val remoteTitle: String,
    val isManualOverride: Boolean = false,
    val matchedAt: Long = 0L,
)

data class BackupRestoreSummary(
    val animeCount: Int,
    val libraryCount: Int,
    val progressCount: Int,
    val mappingCount: Int,
    val collectionCount: Int = 0,
)

data class WebDavConfig(
    val baseUrl: String = "",
    val username: String = "",
    val password: String = "",
) {
    val normalizedUrl: String
        get() = baseUrl.trim()

    val isConfigured: Boolean
        get() = normalizedUrl.startsWith("http://", ignoreCase = true) ||
            normalizedUrl.startsWith("https://", ignoreCase = true)
}

/**
 * Экспорт и импорт полного снимка AniNya в компактный `.anibackup.json.gz`:
 * - Экспортирует только реально используемые записи `anime_cache` (без мусора каталога) и без паролей прокси.
 * - Потоково распаковывает GZIP на `Dispatchers.IO` с защитным лимитом 50 МБ.
 * - Безопасно переназначает ID пользовательских коллекций по `(name, emoji)` и проверяет FK.
 * - Облачная синхронизация через **WebDAV** (UTF-8 Basic Auth, автосоздание папки `MKCOL`, проверка перед сохранением).
 */
@Singleton
class BackupManager @Inject constructor(
    private val database: AniNyaDatabase,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val sourceMappingDao: SourceMappingDao,
    private val collectionDao: CollectionDao,
    private val settingsRepository: SettingsRepository,
    private val secureTokenStore: SecureTokenStore,
    private val smartNotifyScheduler: SmartNotifyScheduler,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    fun getWebDavConfig(): WebDavConfig = WebDavConfig(
        baseUrl = secureTokenStore.getSecret(KEY_WEBDAV_URL).orEmpty(),
        username = secureTokenStore.getSecret(KEY_WEBDAV_USER).orEmpty(),
        password = secureTokenStore.getSecret(KEY_WEBDAV_PASS).orEmpty(),
    )

    fun saveWebDavConfig(config: WebDavConfig) {
        secureTokenStore.putSecret(KEY_WEBDAV_URL, config.baseUrl.trim())
        secureTokenStore.putSecret(KEY_WEBDAV_USER, config.username.trim())
        secureTokenStore.putSecret(KEY_WEBDAV_PASS, config.password)
    }

    suspend fun createSnapshot(): AniNyaBackupSnapshot = withContext(ioDispatcher) {
        val prefs = settingsRepository.userPreferences.first()
        val rawNetwork = settingsRepository.networkSettings.first()
        // Исключаем учётные данные прокси из экспорта (никогда не выгружаем секреты в бекап).
        val sanitizedNetwork = rawNetwork.copy(
            proxy = rawNetwork.proxy.copy(username = "", password = ""),
        )

        val libraryEntries = libraryDao.getAll()
        val episodeProgress = episodeProgressDao.getAll()
        val sourceMappings = sourceMappingDao.getAll()
        val collections = collectionDao.getAllCollections()
        val collectionRefs = collectionDao.getAllCrossRefs()

        // Экспортируем ТОЛЬКО записи anime_cache, на которые ссылаются пользовательские таблицы.
        val referencedIds = buildSet {
            libraryEntries.forEach { add(it.animeId) }
            episodeProgress.forEach { add(it.animeId) }
            sourceMappings.forEach { add(it.animeId) }
            collectionRefs.forEach { add(it.animeId) }
        }.toList()
        val referencedAnimes = if (referencedIds.isEmpty()) {
            emptyList()
        } else {
            animeDao.getByIds(referencedIds)
        }

        AniNyaBackupSnapshot(
            schemaVersion = 3,
            appVersion = "0.5.0",
            animeCache = referencedAnimes.map { it.toBackupDto() },
            libraryEntries = libraryEntries.map { it.toBackupDto() },
            episodeProgress = episodeProgress.map { it.toBackupDto() },
            sourceMappings = sourceMappings.map { it.toBackupDto() },
            userCollections = collections.map {
                BackupCollectionDto(id = it.id, name = it.name, emoji = it.emoji, createdAt = it.createdAt)
            },
            collectionRefs = collectionRefs.map {
                BackupCollectionRefDto(collectionId = it.collectionId, animeId = it.animeId, addedAt = it.addedAt)
            },
            userPreferences = prefs,
            networkSettings = sanitizedNetwork,
        )
    }

    suspend fun exportToStream(output: OutputStream): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        try {
            val snapshot = createSnapshot()
            GZIPOutputStream(output).bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.write(json.encodeToString(snapshot))
            }
            AppResult.Success(
                BackupRestoreSummary(
                    animeCount = snapshot.animeCache.size,
                    libraryCount = snapshot.libraryEntries.size,
                    progressCount = snapshot.episodeProgress.size,
                    mappingCount = snapshot.sourceMappings.size,
                    collectionCount = snapshot.userCollections.size,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Unknown("Ошибка сохранения бекапа: ${t.message}", t))
        }
    }

    suspend fun importFromStream(input: InputStream): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        try {
            val snapshot = decodeGzipStream(json, input)
            AppResult.Success(restoreSnapshot(snapshot))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Parsing("Не удалось прочитать файл бекапа: ${t.message}", t))
        }
    }

    suspend fun testWebDavConnection(config: WebDavConfig): AppResult<Unit> = withContext(ioDispatcher) {
        if (!config.isConfigured) {
            return@withContext AppResult.Error(AppError.Network("Укажите корректный URL WebDAV-сервера"))
        }
        try {
            val targetUrl = resolveWebDavTargetUrl(config.baseUrl)
            val parentUrl = targetUrl.substringBeforeLast('/')
            val req = Request.Builder()
                .url(parentUrl)
                .method("OPTIONS", null)
                .header("User-Agent", WEBDAV_USER_AGENT)
                .applyBasicAuth(config)
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                when {
                    resp.code == 401 || resp.code == 403 ->
                        AppResult.Error(AppError.Unauthorized("WebDAV отклонил авторизацию (HTTP ${resp.code})"))
                    resp.isSuccessful || resp.code == 404 || resp.code == 405 ->
                        AppResult.Success(Unit)
                    else ->
                        AppResult.Error(AppError.Network("WebDAV проверка вернула HTTP ${resp.code}"))
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network("Не удалось подключиться к WebDAV: ${t.message}", t))
        }
    }

    suspend fun uploadToWebDav(config: WebDavConfig): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        if (!config.isConfigured) {
            return@withContext AppResult.Error(AppError.Network("Укажите корректный URL WebDAV-сервера"))
        }
        try {
            val snapshot = createSnapshot()
            val bytes = encodeGzip(json, snapshot)
            val targetUrl = resolveWebDavTargetUrl(config.baseUrl)

            fun buildPutRequest(): Request = Request.Builder()
                .url(targetUrl)
                .put(bytes.toRequestBody("application/gzip".toMediaType()))
                .header("User-Agent", WEBDAV_USER_AGENT)
                .applyBasicAuth(config)
                .build()

            var statusCode = okHttpClient.newCall(buildPutRequest()).execute().use { it.code }
            // Если родительская папка ещё не создана — создаём её через MKCOL и повторяем PUT.
            if (statusCode == 404 || statusCode == 409) {
                val parentUrl = targetUrl.substringBeforeLast('/')
                if (parentUrl.startsWith("http://", ignoreCase = true) || parentUrl.startsWith("https://", ignoreCase = true)) {
                    val mkcolReq = Request.Builder()
                        .url(parentUrl)
                        .method("MKCOL", ByteArray(0).toRequestBody(null))
                        .header("User-Agent", WEBDAV_USER_AGENT)
                        .applyBasicAuth(config)
                        .build()
                    runCatching { okHttpClient.newCall(mkcolReq).execute().close() }
                }
                statusCode = okHttpClient.newCall(buildPutRequest()).execute().use { it.code }
            }

            if (statusCode == 401 || statusCode == 403) {
                return@withContext AppResult.Error(AppError.Unauthorized("WebDAV отклонил авторизацию (HTTP $statusCode)"))
            }
            if (statusCode !in 200..299) {
                throw IllegalStateException("WebDAV PUT вернул HTTP $statusCode")
            }

            // Сохраняем конфиг только после успешного подключения/выгрузки.
            saveWebDavConfig(config)
            AppResult.Success(
                BackupRestoreSummary(
                    animeCount = snapshot.animeCache.size,
                    libraryCount = snapshot.libraryEntries.size,
                    progressCount = snapshot.episodeProgress.size,
                    mappingCount = snapshot.sourceMappings.size,
                    collectionCount = snapshot.userCollections.size,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network(t.message ?: "Ошибка загрузки на WebDAV", t))
        }
    }

    suspend fun downloadFromWebDav(config: WebDavConfig): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        if (!config.isConfigured) {
            return@withContext AppResult.Error(AppError.Network("Укажите корректный URL WebDAV-сервера"))
        }
        try {
            val targetUrl = resolveWebDavTargetUrl(config.baseUrl)
            val req = Request.Builder()
                .url(targetUrl)
                .get()
                .header("User-Agent", WEBDAV_USER_AGENT)
                .applyBasicAuth(config)
                .build()
            val snapshot = okHttpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    return@withContext AppResult.Error(AppError.Unauthorized("WebDAV отклонил авторизацию (HTTP ${resp.code})"))
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("WebDAV GET вернул HTTP ${resp.code}")
                }
                decodeGzipStream(json, resp.body.byteStream())
            }
            // Сохраняем конфиг только после успешного скачивания.
            saveWebDavConfig(config)
            AppResult.Success(restoreSnapshot(snapshot))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network(t.message ?: "Ошибка восстановления с WebDAV", t))
        }
    }

    private suspend fun restoreSnapshot(snapshot: AniNyaBackupSnapshot): BackupRestoreSummary {
        database.withTransaction {
            if (snapshot.animeCache.isNotEmpty()) {
                animeDao.upsertAll(snapshot.animeCache.map { it.toEntity() })
            }
            if (snapshot.libraryEntries.isNotEmpty()) {
                libraryDao.upsertAll(snapshot.libraryEntries.map { it.toEntity() })
            }
            if (snapshot.episodeProgress.isNotEmpty()) {
                episodeProgressDao.upsertAll(snapshot.episodeProgress.map { it.toEntity() })
            }
            if (snapshot.sourceMappings.isNotEmpty()) {
                sourceMappingDao.upsertAll(snapshot.sourceMappings.map { it.toEntity() })
            }

            // Переназначаем ID коллекций по (name, emoji), чтобы не конфликтовать с локальным AUTOINCREMENT
            // и не перезаписывать существующие коллекции.
            val existingCollectionsByKey = collectionDao.getAllCollections()
                .associate { (it.name.trim() to it.emoji.trim()) to it.id }
                .toMutableMap()
            val oldIdToLocalId = HashMap<Long, Long>(snapshot.userCollections.size)

            for (col in snapshot.userCollections) {
                val key = col.name.trim() to col.emoji.trim()
                val existingId = existingCollectionsByKey[key]
                val resolvedId = if (existingId != null) {
                    existingId
                } else {
                    val insertedId = collectionDao.insertCollection(
                        UserCollectionEntity(
                            id = 0L,
                            name = col.name,
                            emoji = col.emoji,
                            createdAt = col.createdAt,
                        ),
                    )
                    existingCollectionsByKey[key] = insertedId
                    insertedId
                }
                oldIdToLocalId[col.id] = resolvedId
            }

            // Вставляем связи только для валидных переназначенных коллекций (исправлен баг инвертированного FK-фильтра).
            val validCollectionIds = oldIdToLocalId.keys
            if (snapshot.collectionRefs.isNotEmpty() && validCollectionIds.isNotEmpty()) {
                val refsToInsert = snapshot.collectionRefs
                    .filter { it.collectionId in validCollectionIds }
                    .mapNotNull { ref ->
                        val mappedId = oldIdToLocalId[ref.collectionId] ?: return@mapNotNull null
                        CollectionAnimeCrossRef(
                            collectionId = mappedId,
                            animeId = ref.animeId,
                            addedAt = ref.addedAt,
                        )
                    }
                if (refsToInsert.isNotEmpty()) {
                    collectionDao.addAnimeRefsToCollections(refsToInsert)
                }
            }
        }

        // Сохраняем текущие trustedExtensionSignatures устройства (бекап не должен подменять доверенные подписи APK).
        settingsRepository.updateUserPreferences { existing ->
            snapshot.userPreferences.copy(
                trustedExtensionSignatures = existing.trustedExtensionSignatures,
            )
        }

        // Восстанавливаем несекретные сетевые настройки, не перезаписывая локальные логин/пароль прокси.
        snapshot.networkSettings?.let { restoredNet ->
            settingsRepository.updateNetworkSettings { existing ->
                restoredNet.copy(
                    proxy = restoredNet.proxy.copy(
                        username = existing.proxy.username,
                        password = existing.proxy.password,
                    ),
                )
            }
        }

        // Пересинхронизируем расписание фоновых уведомлений под восстановленные настройки.
        val restoredPrefs = settingsRepository.userPreferences.first()
        smartNotifyScheduler.syncSchedule(
            enabled = restoredPrefs.notificationsEnabled,
            intervalHours = restoredPrefs.notifyIntervalHours,
        )

        return BackupRestoreSummary(
            animeCount = snapshot.animeCache.size,
            libraryCount = snapshot.libraryEntries.size,
            progressCount = snapshot.episodeProgress.size,
            mappingCount = snapshot.sourceMappings.size,
            collectionCount = snapshot.userCollections.size,
        )
    }

    private fun Request.Builder.applyBasicAuth(config: WebDavConfig): Request.Builder {
        val user = config.username.trim()
        if (user.isNotBlank()) {
            header("Authorization", Credentials.basic(user, config.password, StandardCharsets.UTF_8))
        }
        return this
    }

    private fun AnimeEntity.toBackupDto() = BackupAnimeDto(
        id = id,
        shikimoriId = shikimoriId,
        malId = malId,
        anilistId = anilistId,
        anilibertyId = anilibertyId,
        titleRu = titleRu,
        titleEn = titleEn,
        titleRomaji = titleRomaji,
        synonymsJson = synonymsJson,
        description = description,
        posterUrl = posterUrl,
        bannerUrl = bannerUrl,
        episodesTotal = episodesTotal,
        episodesAired = episodesAired,
        status = status,
        kind = kind,
        year = year,
        score = score,
        genresJson = genresJson,
        seedColorArgb = seedColorArgb,
        updatedAt = updatedAt,
    )

    private fun BackupAnimeDto.toEntity() = AnimeEntity(
        id = id,
        shikimoriId = shikimoriId,
        malId = malId,
        anilistId = anilistId,
        anilibertyId = anilibertyId,
        titleRu = titleRu,
        titleEn = titleEn,
        titleRomaji = titleRomaji,
        synonymsJson = synonymsJson,
        description = description,
        posterUrl = posterUrl,
        bannerUrl = bannerUrl,
        episodesTotal = episodesTotal,
        episodesAired = episodesAired,
        status = status,
        kind = kind,
        year = year,
        score = score,
        genresJson = genresJson,
        seedColorArgb = seedColorArgb,
        updatedAt = updatedAt,
    )

    private fun LibraryEntryEntity.toBackupDto() = BackupLibraryEntryDto(
        animeId = animeId,
        status = status,
        score = score,
        watchedEpisodesCount = watchedEpisodesCount,
        preferredProviderId = preferredProviderId,
        preferredVoiceover = preferredVoiceover,
        notifyNewEpisodes = notifyNewEpisodes,
        lastNotifiedEpisode = lastNotifiedEpisode,
        rewatchCount = rewatchCount,
        userNote = userNote,
        updatedAt = updatedAt,
    )

    private fun BackupLibraryEntryDto.toEntity() = LibraryEntryEntity(
        animeId = animeId,
        status = status,
        score = score,
        watchedEpisodesCount = watchedEpisodesCount,
        preferredProviderId = preferredProviderId,
        preferredVoiceover = preferredVoiceover,
        notifyNewEpisodes = notifyNewEpisodes,
        lastNotifiedEpisode = lastNotifiedEpisode,
        rewatchCount = rewatchCount.coerceAtLeast(0),
        userNote = userNote,
        updatedAt = updatedAt,
    )

    private fun EpisodeProgressEntity.toBackupDto() = BackupEpisodeProgressDto(
        animeId = animeId,
        episodeNumber = episodeNumber,
        positionMs = positionMs,
        durationMs = durationMs,
        isWatched = isWatched,
        lastProviderId = lastProviderId,
        lastVoiceover = lastVoiceover,
        watchedAt = watchedAt,
    )

    private fun BackupEpisodeProgressDto.toEntity() = EpisodeProgressEntity(
        animeId = animeId,
        episodeNumber = episodeNumber,
        positionMs = positionMs,
        durationMs = durationMs,
        isWatched = isWatched,
        lastProviderId = lastProviderId,
        lastVoiceover = lastVoiceover,
        watchedAt = watchedAt,
    )

    private fun SourceTitleMappingEntity.toBackupDto() = BackupSourceMappingDto(
        animeId = animeId,
        providerId = providerId,
        remoteUrl = remoteUrl,
        remoteTitle = remoteTitle,
        isManualOverride = isManualOverride,
        matchedAt = matchedAt,
    )

    private fun BackupSourceMappingDto.toEntity() = SourceTitleMappingEntity(
        animeId = animeId,
        providerId = providerId,
        remoteUrl = remoteUrl,
        remoteTitle = remoteTitle,
        isManualOverride = isManualOverride,
        matchedAt = matchedAt,
    )

    companion object {
        const val DEFAULT_BACKUP_FILENAME = "aninya-backup.anibackup.json.gz"
        const val MAX_DECOMPRESSED_BYTES = 50L * 1024L * 1024L
        private const val WEBDAV_USER_AGENT = "AniNya-Android/0.5"
        private const val KEY_WEBDAV_URL = "webdav_url"
        private const val KEY_WEBDAV_USER = "webdav_user"
        private const val KEY_WEBDAV_PASS = "webdav_pass"

        internal fun resolveWebDavTargetUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim().trimEnd('/')
            return if (
                trimmed.endsWith(DEFAULT_BACKUP_FILENAME, ignoreCase = true) ||
                trimmed.endsWith(".anibackup.json.gz", ignoreCase = true)
            ) {
                trimmed
            } else {
                "$trimmed/$DEFAULT_BACKUP_FILENAME"
            }
        }

        internal fun encodeGzip(json: Json, snapshot: AniNyaBackupSnapshot): ByteArray {
            val raw = json.encodeToString(snapshot).toByteArray(StandardCharsets.UTF_8)
            val baos = ByteArrayOutputStream()
            GZIPOutputStream(baos).use { gz -> gz.write(raw) }
            return baos.toByteArray()
        }

        internal fun decodeGzip(json: Json, bytes: ByteArray): AniNyaBackupSnapshot =
            decodeGzipStream(json, ByteArrayInputStream(bytes))

        internal fun decodeGzipStream(
            json: Json,
            input: InputStream,
            maxDecompressedBytes: Long = MAX_DECOMPRESSED_BYTES,
        ): AniNyaBackupSnapshot {
            val pushback = PushbackInputStream(input, 2)
            val header = ByteArray(2)
            val headerRead = pushback.read(header)
            if (headerRead > 0) {
                pushback.unread(header, 0, headerRead)
            }
            val isGzip = headerRead == 2 && header[0] == 0x1f.toByte() && header[1] == 0x8b.toByte()
            val decodedStream: InputStream = if (isGzip) GZIPInputStream(pushback) else pushback

            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var totalRead = 0L
            decodedStream.use { stream ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    totalRead += read
                    if (totalRead > maxDecompressedBytes) {
                        throw IllegalArgumentException(
                            "Размер распакованного файла бекапа превышает допустимый предел (${maxDecompressedBytes / (1024 * 1024)} МБ)",
                        )
                    }
                    out.write(buffer, 0, read)
                }
            }
            val text = out.toString(StandardCharsets.UTF_8.name())
            return json.decodeFromString<AniNyaBackupSnapshot>(text)
        }
    }
}

