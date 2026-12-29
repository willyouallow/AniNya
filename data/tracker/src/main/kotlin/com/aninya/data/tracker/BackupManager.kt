package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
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
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.ExperimentalSerializationApi
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import java.io.FilterInputStream
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

@Serializable
data class AniNyaBackupSnapshot(
    @kotlinx.serialization.Required val schemaVersion: Int = 4,
    val createdAt: Long = System.currentTimeMillis(),
    val appVersion: String = "unknown",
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
    val rewatchCount: Int = 0,
    val userNote: String? = null,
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
    val showInHistory: Boolean = true,
    val nextEpisodeNumber: Int? = null,
    val rewatching: Boolean = false,
    val repeatCount: Int = 0,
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

@Serializable
data class WebDavConfig(
    val baseUrl: String = "",
    val username: String = "",
    val password: String = "",
) {
    val isConfigured: Boolean
        get() = baseUrl.trim().toHttpUrlOrNull()?.let { url ->
            url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
                url.query == null && url.fragment == null
        } == true

    override fun toString(): String = "WebDavConfig(configured=$isConfigured)"
}

/**
 * Экспорт и импорт полного снимка AniNya в компактный `.anibackup.json.gz`:
 * - Локальные файлы через Android SAF (`OutputStream` / `InputStream`).
 * - Облачная синхронизация через **WebDAV** (Яндекс.Диск, Nextcloud, Synology и др.) поверх единого OkHttpClient.
 */
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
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
    fun backupFilename(automatic: Boolean): String {
        val stem = if (automatic) "aninya-automatic" else "aninya-backup"
        return secureTokenStore.profile.scopedName(stem) + ".anibackup.json.gz"
    }

    fun getWebDavConfig(): WebDavConfig = WebDavConfig(
        baseUrl = secureTokenStore.getSecret(KEY_WEBDAV_URL).orEmpty(),
        username = secureTokenStore.getSecret(KEY_WEBDAV_USER).orEmpty(),
        password = secureTokenStore.getSecret(KEY_WEBDAV_PASS).orEmpty(),
    )

    fun saveWebDavConfig(config: WebDavConfig): Boolean = secureTokenStore.putSecrets(
        mapOf(
            KEY_WEBDAV_URL to config.baseUrl.trim(), KEY_WEBDAV_USER to config.username.trim(),
            KEY_WEBDAV_PASS to config.password,
        ),
    )

    suspend fun createSnapshot(): AniNyaBackupSnapshot = withContext(ioDispatcher) {
        val prefs = settingsRepository.userPreferences.first()
        database.withTransaction {
            AniNyaBackupSnapshot(
                schemaVersion = 4,
                appVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty(),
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
                userPreferences = portablePreferences(prefs),
            )
        }
    }

    suspend fun exportToStream(output: OutputStream): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        try {
            val snapshot = createSnapshot()
            writeGzip(json, snapshot, output)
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
            AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_could_not_save_backup, t.message), t))
        }
    }

    suspend fun importFromStream(input: InputStream): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        try {
            val snapshot = readBackup(json, input)
            AppResult.Success(restoreSnapshot(snapshot))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_read_backup_file, t.message), t))
        }
    }

    private val davClient by lazy {
        okHttpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }

    suspend fun uploadToWebDav(
        config: WebDavConfig,
        automatic: Boolean = false,
    ): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        if (!config.isConfigured) {
            return@withContext AppResult.Error(AppError.Network(appText(TextRes.string.aninya_enter_an_https_webdav_folder_url_without)))
        }
        if (!automatic && !saveWebDavConfig(config)) {
            return@withContext AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_could_not_save_webdav_settings)))
        }
        try {
            val snapshot = createSnapshot()
            val bytes = encodeGzip(json, snapshot)
            val filename = backupFilename(automatic)
            val targetUrl = "${config.baseUrl.trim().trimEnd('/')}/$filename"
            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .put(bytes.toRequestBody("application/gzip".toMediaType()))
                .header("User-Agent", "AniNya-Android/0.4")
            if (config.username.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(config.username, config.password))
            }
            davClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException(appText(TextRes.string.aninya_webdav_put_returned_http, resp.code))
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
            AppResult.Error(AppError.Network(t.message ?: appText(TextRes.string.aninya_webdav_upload_failed), t))
        }
    }

    suspend fun downloadFromWebDav(
        config: WebDavConfig,
        automatic: Boolean = false,
        filename: String = backupFilename(automatic),
    ): AppResult<BackupRestoreSummary> = withContext(ioDispatcher) {
        if (!config.isConfigured) {
            return@withContext AppResult.Error(AppError.Network(appText(TextRes.string.aninya_enter_an_https_webdav_folder_url_without)))
        }
        if (!automatic && !saveWebDavConfig(config)) {
            return@withContext AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_could_not_save_webdav_settings)))
        }
        try {
            require(isBackupFilename(filename)) { appText(TextRes.string.invalid_backup_filename) }
            val targetUrl = "${config.baseUrl.trim().trimEnd('/')}/$filename"
            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .get()
                .header("User-Agent", "AniNya-Android/0.4")
            if (config.username.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(config.username, config.password))
            }
            val snapshot = davClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException(appText(TextRes.string.aninya_webdav_get_returned_http, resp.code))
                }
                readBackup(json, resp.body.byteStream())
            }
            AppResult.Success(restoreSnapshot(snapshot))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network(t.message ?: appText(TextRes.string.aninya_webdav_restore_failed), t))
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
        settingsRepository.updateUserPreferences { local -> portablePreferences(snapshot.userPreferences, local) }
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
        rewatchCount = rewatchCount.coerceAtLeast(0),
        userNote = userNote,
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
        rewatchCount = rewatchCount.coerceAtLeast(0),
        userNote = userNote,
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
        showInHistory = showInHistory,
        nextEpisodeNumber = nextEpisodeNumber,
        rewatching = rewatching,
        repeatCount = repeatCount.coerceAtLeast(0),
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
        showInHistory = showInHistory,
        nextEpisodeNumber = nextEpisodeNumber,
        rewatching = rewatching,
        repeatCount = repeatCount.coerceAtLeast(0),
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
        private val backupName = Regex("""aninya-(?:backup|automatic)(?:_[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})?\.anibackup\.json\.gz""")
        fun isBackupFilename(value: String): Boolean = backupName.matches(value)

        private const val KEY_WEBDAV_URL = "webdav_url"
        private const val KEY_WEBDAV_USER = "webdav_user"
        private const val KEY_WEBDAV_PASS = "webdav_pass"

        internal fun portablePreferences(source: UserPreferences, device: UserPreferences = UserPreferences()) =
            source.copy(
                trustedExtensionSignatures = device.trustedExtensionSignatures,
                extensionRepoUrls = device.extensionRepoUrls,
                githubUpdateRepo = device.githubUpdateRepo,
                autoBackupIntervalDays = device.autoBackupIntervalDays,
                autoBackupWifiOnly = device.autoBackupWifiOnly,
                torrServeUrl = device.torrServeUrl,
                appLockEnabled = device.appLockEnabled,
            )

        @OptIn(ExperimentalSerializationApi::class)
        private fun writeGzip(json: Json, snapshot: AniNyaBackupSnapshot, output: OutputStream) {
            val safe = snapshot.copy(userPreferences = portablePreferences(snapshot.userPreferences))
            val wrapper = object : java.io.FilterOutputStream(output) {
                override fun close() = flush()
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            }
            GZIPOutputStream(wrapper).use { json.encodeToStream(safe, it) }
        }

        internal fun encodeGzip(json: Json, snapshot: AniNyaBackupSnapshot): ByteArray =
            ByteArrayOutputStream().also { writeGzip(json, snapshot, it) }.toByteArray()

        internal fun decodeGzip(json: Json, bytes: ByteArray): AniNyaBackupSnapshot =
            readBackup(json, ByteArrayInputStream(bytes))

        @OptIn(ExperimentalSerializationApi::class)
        internal fun readBackup(json: Json, input: InputStream, maxBytes: Long = 64L * 1024 * 1024): AniNyaBackupSnapshot {
            val raw = LimitedInput(input, maxBytes).buffered()
            raw.mark(2)
            val gzip = raw.read() == 0x1f && raw.read() == 0x8b
            raw.reset()
            val decoded = if (gzip) GZIPInputStream(raw) else raw
            val snapshot = LimitedInput(decoded, maxBytes).use {
                val data = json.decodeFromStream<AniNyaBackupSnapshot>(it)
                require(it.read() == -1) { appText(TextRes.string.aninya_unknown_backup_format) }
                data
            }
            require(snapshot.schemaVersion in 1..4) { appText(TextRes.string.aninya_unknown_backup_format) }
            return snapshot.copy(userPreferences = portablePreferences(snapshot.userPreferences))
        }

        private class LimitedInput(input: InputStream, private var left: Long) : FilterInputStream(input) {
            override fun read(): Int = super.read().also { if (it >= 0) count(1) }

            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, minOf(len.toLong(), left + 1).toInt()).also { if (it > 0) count(it) }

            private fun count(n: Int) {
                left -= n
                require(left >= 0) { appText(TextRes.string.aninya_backup_exceeds_the_size_limit) }
            }
        }
    }
}
