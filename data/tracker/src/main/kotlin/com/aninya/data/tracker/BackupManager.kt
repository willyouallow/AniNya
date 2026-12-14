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
import com.aninya.core.model.UserPreferences
import com.aninya.core.model.WatchStatus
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
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class AniNyaBackupSnapshot(
    val schemaVersion: Int = 2,
    val createdAt: Long = System.currentTimeMillis(),
    val appVersion: String = "0.4.0",
    val animeCache: List<BackupAnimeDto> = emptyList(),
    val libraryEntries: List<BackupLibraryEntryDto> = emptyList(),
    val episodeProgress: List<BackupEpisodeProgressDto> = emptyList(),
    val sourceMappings: List<BackupSourceMappingDto> = emptyList(),
    val userCollections: List<BackupCollectionDto> = emptyList(),
    val collectionRefs: List<BackupCollectionRefDto> = emptyList(),
    val userPreferences: UserPreferences = UserPreferences(),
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
    val isConfigured: Boolean
        get() = baseUrl.startsWith("http://") || baseUrl.startsWith("https://")
}

/**
 * Экспорт и импорт полного снимка AniNya в компактный `.anibackup.json.gz`:
 * - Локальные файлы через Android SAF (`OutputStream` / `InputStream`).
 * - Облачная синхронизация через **WebDAV** (Яндекс.Диск, Nextcloud, Synology и др.) поверх единого OkHttpClient.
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
        AniNyaBackupSnapshot(
            schemaVersion = 2,
            appVersion = "0.4.0",
            animeCache = animeDao.getAll().map { it.toBackupDto() },
            libraryEntries = libraryDao.getAll().map { it.toBackupDto() },
            episodeProgress = episodeProgressDao.getAll().map { it.toBackupDto() },
            sourceMappings = sourceMappingDao.getAll().map { it.toBackupDto() },
            userCollections = collectionDao.getAllCollections().map {
                BackupCollectionDto(id = it.id, name = it.name, emoji = it.emoji, createdAt = it.createdAt)
            },
            collectionRefs = collectionDao.getAllCrossRefs().map {
                BackupCollectionRefDto(collectionId = it.collectionId, animeId = it.animeId, addedAt = it.addedAt)
            },
            userPreferences = prefs,
        )
    }

    suspend fun exportToStream(output: OutputStream): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        try {
            val snapshot = createSnapshot()
            val bytes = encodeGzip(json, snapshot)
            output.write(bytes)
            output.flush()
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
            val bytes = input.readBytes()
            val snapshot = decodeGzip(json, bytes)
            AppResult.Success(restoreSnapshot(snapshot))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Parsing("Не удалось прочитать файл бекапа: ${t.message}", t))
        }
    }

    suspend fun uploadToWebDav(config: WebDavConfig): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        if (!config.isConfigured) {
            return@withContext AppResult.Error(AppError.Network("Укажите корректный URL WebDAV-сервера"))
        }
        saveWebDavConfig(config)
        try {
            val snapshot = createSnapshot()
            val bytes = encodeGzip(json, snapshot)
            val targetUrl = "${config.baseUrl.trimEnd('/')}/$DEFAULT_BACKUP_FILENAME"
            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .put(bytes.toRequestBody("application/gzip".toMediaType()))
                .header("User-Agent", "AniNya-Android/0.4")
            if (config.username.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(config.username, config.password))
            }
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("WebDAV PUT вернул HTTP ${resp.code}")
                }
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
            AppResult.Error(AppError.Network(t.message ?: "Ошибка загрузки на WebDAV", t))
        }
    }

    suspend fun downloadFromWebDav(config: WebDavConfig): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        if (!config.isConfigured) {
            return@withContext AppResult.Error(AppError.Network("Укажите корректный URL WebDAV-сервера"))
        }
        saveWebDavConfig(config)
        try {
            val targetUrl = "${config.baseUrl.trimEnd('/')}/$DEFAULT_BACKUP_FILENAME"
            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .get()
                .header("User-Agent", "AniNya-Android/0.4")
            if (config.username.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(config.username, config.password))
            }
            val bytes = okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("WebDAV GET вернул HTTP ${resp.code}")
                }
                resp.body.bytes()
            }
            val snapshot = decodeGzip(json, bytes)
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
            if (snapshot.userCollections.isNotEmpty()) {
                collectionDao.upsertCollections(
                    snapshot.userCollections.map {
                        UserCollectionEntity(
                            id = it.id,
                            name = it.name,
                            emoji = it.emoji,
                            createdAt = it.createdAt,
                        )
                    },
                )
            }
            if (snapshot.collectionRefs.isNotEmpty()) {
                val validCollectionIds = snapshot.userCollections.map { it.id }.toSet()
                val refsToInsert = snapshot.collectionRefs
                    .filter { validCollectionIds.isEmpty() || it.collectionId in validCollectionIds }
                    .map {
                        CollectionAnimeCrossRef(
                            collectionId = it.collectionId,
                            animeId = it.animeId,
                            addedAt = it.addedAt,
                        )
                    }
                if (refsToInsert.isNotEmpty()) {
                    collectionDao.addAnimeRefsToCollections(refsToInsert)
                }
            }
        }
        settingsRepository.updateUserPreferences { snapshot.userPreferences }
        return BackupRestoreSummary(
            animeCount = snapshot.animeCache.size,
            libraryCount = snapshot.libraryEntries.size,
            progressCount = snapshot.episodeProgress.size,
            mappingCount = snapshot.sourceMappings.size,
            collectionCount = snapshot.userCollections.size,
        )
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
        private const val KEY_WEBDAV_URL = "webdav_url"
        private const val KEY_WEBDAV_USER = "webdav_user"
        private const val KEY_WEBDAV_PASS = "webdav_pass"

        internal fun encodeGzip(json: Json, snapshot: AniNyaBackupSnapshot): ByteArray {
            val raw = json.encodeToString(snapshot).toByteArray(Charsets.UTF_8)
            val baos = ByteArrayOutputStream()
            GZIPOutputStream(baos).use { gz -> gz.write(raw) }
            return baos.toByteArray()
        }

        internal fun decodeGzip(json: Json, bytes: ByteArray): AniNyaBackupSnapshot {
            val text = if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                String(bytes, Charsets.UTF_8)
            }
            return json.decodeFromString<AniNyaBackupSnapshot>(text)
        }
    }
}
