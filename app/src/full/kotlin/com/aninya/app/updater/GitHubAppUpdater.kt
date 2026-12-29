package com.aninya.app.updater

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import com.aninya.app.BuildConfig
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
private data class GitHubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val downloadUrl: String = "",
    val size: Long = 0L,
)

/**
 * Автоапдейтер через GitHub Releases API с обязательной проверкой SHA-256 (только для `full`-флейвора).
 */
@Singleton
class GitHubAppUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : AppUpdater {

    override val isSupported: Boolean = true

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun checkForUpdate(
        repoSlug: String,
        currentVersion: String,
    ): AppResult<AppUpdateInfo?> = withContext(ioDispatcher) {
        val slug = ReleaseUpdateLogic.normalizeRepoSlug(repoSlug)
            ?: return@withContext AppResult.Error(
                AppError.Unknown(appText(TextRes.string.aninya_enter_a_github_repository_in_owner_repo)),
            )

        val updatesDir = updatesCacheDir()

        try {
            val request = Request.Builder()
                .url("https://api.github.com/repos/$slug/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .build()

            val call = okHttpClient.newCall(request)
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause is CancellationException) call.cancel()
            }

            val body = try {
                call.execute().use { resp ->
                    if (resp.code == 404) {
                        return@withContext AppResult.Error(
                            AppError.Network("Релизы в репозитории $slug ещё не опубликованы"),
                        )
                    }
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Error(
                            AppError.Network("GitHub API вернул HTTP ${resp.code}"),
                        )
                    }
                    resp.body.string()
                }
            } finally {
                cancelHandle?.dispose()
            }

            currentCoroutineContext().ensureActive()

            val release = json.decodeFromString<GitHubReleaseDto>(body)
            val normalizedLatest = ReleaseUpdateLogic.normalizeVersion(release.tagName)
            if (!ReleaseUpdateLogic.isNewerVersion(release.tagName, currentVersion)) {
                pruneOldUpdates(updatesDir, keepFileName = null)
                return@withContext AppResult.Success(null)
            }

            val mappedAssets = release.assets.map {
                ReleaseAsset(name = it.name, downloadUrl = it.downloadUrl, sizeBytes = it.size)
            }
            val apkAsset = ReleaseUpdateLogic.selectBestApkAsset(
                assets = mappedAssets,
                supportedAbis = Build.SUPPORTED_ABIS.toList(),
                preferFullFlavor = BuildConfig.HAS_EXTENSIONS,
            ) ?: return@withContext AppResult.Error(
                AppError.Unknown(
                    "В релизе ${release.tagName} нет подходящего APK для ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}",
                ),
            )

            pruneOldUpdates(updatesDir, keepFileName = sanitizeFileName(apkAsset.name))

            // Пытаемся подтянуть SHA256SUMS.txt, если он прикреплён к релизу, иначе ищем SHA-256 в описании
            val checksumAsset = mappedAssets.firstOrNull {
                it.name.contains("sha256", ignoreCase = true) ||
                    it.name.contains("checksum", ignoreCase = true)
            }
            val checksumText = checksumAsset?.let { fetchText(it.downloadUrl) }
                ?: release.body.orEmpty()
            val expectedSha256 = ReleaseUpdateLogic.extractSha256ForFile(checksumText, apkAsset.name)
                ?: ReleaseUpdateLogic.extractSha256ForFile(release.body.orEmpty(), apkAsset.name)

            AppResult.Success(
                AppUpdateInfo(
                    versionTag = release.tagName,
                    normalizedVersion = normalizedLatest,
                    releaseName = release.name?.takeIf { it.isNotBlank() } ?: release.tagName,
                    changelog = release.body?.trim().orEmpty(),
                    htmlUrl = release.htmlUrl,
                    apkName = apkAsset.name,
                    apkDownloadUrl = apkAsset.downloadUrl,
                    apkSizeBytes = apkAsset.sizeBytes,
                    expectedSha256 = expectedSha256,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            AppResult.Error(AppError.Network("Ошибка проверки обновлений: ${e.message}", e))
        }
    }

    override suspend fun downloadAndInstall(
        update: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): AppResult<Unit> = withContext(ioDispatcher) {
        // Проверяем наличие SHA-256 ДО начала скачивания, чтобы не тратить трафик на неподписанный релиз.
        val expectedSha256 = update.expectedSha256?.trim()?.takeIf { it.isNotBlank() }
            ?: return@withContext AppResult.Error(
                AppError.Unknown(
                    "В релизе отсутствует контрольная сумма SHA-256 (SHA256SUMS.txt) — установка заблокирована для безопасности.",
                ),
            )

        val updatesDir = updatesCacheDir()
        val safeName = sanitizeFileName(update.apkName)
        val targetFile = File(updatesDir, safeName)
        val tmpFile = File(updatesDir, "${java.util.UUID.randomUUID()}.apk")

        pruneOldUpdates(updatesDir, keepFileName = safeName)

        try {
            // Переиспользуем уже скачанный и прошедший SHA-256 проверку APK (например, после выдачи разрешения на установку).
            val hasVerifiedCache = targetFile.exists() &&
                targetFile.isFile &&
                targetFile.length() > 0L &&
                computeFileSha256(targetFile).equals(expectedSha256, ignoreCase = true)

            if (hasVerifiedCache) {
                val cachedSize = targetFile.length()
                onProgress(cachedSize, cachedSize)
            } else {
                if (targetFile.exists()) targetFile.delete()
                if (tmpFile.exists()) tmpFile.delete()

                val request = Request.Builder().url(update.apkDownloadUrl).build()
                val call = okHttpClient.newCall(request)
                val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) call.cancel()
                }

                val actualSha256 = try {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) {
                            error("Не удалось скачать APK: HTTP ${resp.code}")
                        }
                        val body = resp.body
                        val total = body.contentLength().takeIf { it > 0L } ?: update.apkSizeBytes
                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(32 * 1024)
                        var downloaded = 0L
                        var lastEmitTimeMs = 0L
                        var lastEmitPercent = -1

                        body.byteStream().use { input ->
                            FileOutputStream(tmpFile).use { out ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read <= 0) break
                                    out.write(buffer, 0, read)
                                    digest.update(buffer, 0, read)
                                    downloaded += read

                                    val now = SystemClock.elapsedRealtime()
                                    val currentPercent = if (total > 0L) {
                                        ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                    } else {
                                        -1
                                    }
                                    val shouldEmit = lastEmitTimeMs == 0L ||
                                        (now - lastEmitTimeMs) >= PROGRESS_THROTTLE_MS ||
                                        (currentPercent >= 0 && currentPercent - lastEmitPercent >= PROGRESS_STEP_PERCENT) ||
                                        (total > 0L && downloaded >= total)
                                    if (shouldEmit) {
                                        lastEmitTimeMs = now
                                        if (currentPercent >= 0) lastEmitPercent = currentPercent
                                        onProgress(downloaded, total)
                                    }
                                }
                            }
                        }
                        if (total > 0L) {
                            onProgress(downloaded, total)
                        }
                        digest.digest().joinToString("") { "%02x".format(it) }
                    }
                } finally {
                    cancelHandle?.dispose()
                }

                currentCoroutineContext().ensureActive()

                if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                    tmpFile.delete()
                    error("Контрольная сумма SHA-256 не совпала! Установка заблокирована.")
                }

                if (targetFile.exists()) targetFile.delete()
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
            }

            require(matchesInstalledPackage(targetFile)) { appText(TextRes.string.invalid_apk) }
            if (!context.packageManager.canRequestPackageInstalls()) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(settingsIntent) }
                error("Разрешите установку приложений из этого источника в открывшихся настройках и нажмите «Установить» ещё раз (APK уже скачан и проверен).")
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                targetFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
            AppResult.Success(Unit)
        } catch (ce: CancellationException) {
            tmpFile.delete()
            throw ce
        } catch (e: Throwable) {
            tmpFile.delete()
            AppResult.Error(AppError.Unknown(e.message ?: "Ошибка установки обновления", e))
        }
    }

    @Suppress("DEPRECATION")
    private fun matchesInstalledPackage(apk: File): Boolean {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else PackageManager.GET_SIGNATURES
        val current = pm.getPackageInfo(context.packageName, flags)
        val candidate = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
        fun PackageInfo.signers(): Set<String> {
            val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                signingInfo?.apkContentsSigners
            } else signatures
            return certs.orEmpty().map { it.toCharsString() }.toSet()
        }
        return ReleaseUpdateLogic.acceptsPackage(
            context.packageName, current.signers(), candidate.packageName, candidate.signers(),
        )
    }

    private fun updatesCacheDir(): File = File(context.cacheDir, "updates").apply { mkdirs() }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun pruneOldUpdates(updatesDir: File, keepFileName: String?) {
        runCatching {
            updatesDir.listFiles()?.forEach { file ->
                if (keepFileName == null || file.name != keepFileName) {
                    file.delete()
                }
            }
        }
    }

    private suspend fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun fetchText(url: String): String? = try {
        val req = Request.Builder().url(url).build()
        val call = okHttpClient.newCall(req)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) call.cancel()
        }
        try {
            call.execute().use { resp ->
                if (resp.isSuccessful) resp.body.string() else null
            }
        } finally {
            cancelHandle?.dispose()
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val PROGRESS_THROTTLE_MS = 250L
        private const val PROGRESS_STEP_PERCENT = 2
    }
}
