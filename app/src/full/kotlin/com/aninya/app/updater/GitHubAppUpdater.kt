package com.aninya.app.updater

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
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
                AppError.Unknown("Укажите репозиторий GitHub в формате owner/repo"),
            )

        runCatching {
            val request = Request.Builder()
                .url("https://api.github.com/repos/$slug/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .build()

            val body = okHttpClient.newCall(request).execute().use { resp ->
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

            val release = json.decodeFromString<GitHubReleaseDto>(body)
            val normalizedLatest = ReleaseUpdateLogic.normalizeVersion(release.tagName)
            if (!ReleaseUpdateLogic.isNewerVersion(release.tagName, currentVersion)) {
                return@withContext AppResult.Success(null)
            }

            val mappedAssets = release.assets.map {
                ReleaseAsset(name = it.name, downloadUrl = it.downloadUrl, sizeBytes = it.size)
            }
            val apkAsset = ReleaseUpdateLogic.selectBestApkAsset(
                assets = mappedAssets,
                supportedAbis = Build.SUPPORTED_ABIS.toList(),
                preferFullFlavor = true,
            ) ?: return@withContext AppResult.Error(
                AppError.Unknown("В релизе ${release.tagName} нет подходящего APK для ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}"),
            )

            // Пытаемся подтянуть SHA256SUMS.txt, если он прикреплён к релизу, иначе ищем SHA-256 в описании
            val checksumAsset = mappedAssets.firstOrNull {
                it.name.contains("sha256", ignoreCase = true) ||
                    it.name.contains("checksum", ignoreCase = true)
            }
            val checksumText = checksumAsset?.let { fetchText(it.downloadUrl) }
                ?: release.body.orEmpty()
            val expectedSha256 = ReleaseUpdateLogic.extractSha256ForFile(checksumText, apkAsset.name)
                ?: ReleaseUpdateLogic.extractSha256ForFile(release.body.orEmpty(), apkAsset.name)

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
            )
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { e -> AppResult.Error(AppError.Network("Ошибка проверки обновлений: ${e.message}", e)) },
        )
    }

    override suspend fun downloadAndInstall(
        update: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): AppResult<Unit> = withContext(ioDispatcher) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeName = update.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val targetFile = File(updatesDir, safeName)
        val tmpFile = File(updatesDir, "$safeName.part")

        runCatching {
            val request = Request.Builder().url(update.apkDownloadUrl).build()
            val actualSha256 = okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("Не удалось скачать APK: HTTP ${resp.code}")
                }
                val body = resp.body
                val total = body.contentLength().takeIf { it > 0L } ?: update.apkSizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(32 * 1024)
                var downloaded = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { out ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, total)
                        }
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }

            if (update.expectedSha256.isNullOrBlank()) {
                tmpFile.delete()
                error("В релизе отсутствует контрольная сумма SHA-256 (SHA256SUMS.txt) — установка заблокирована для безопасности.")
            }
            if (!actualSha256.equals(update.expectedSha256, ignoreCase = true)) {
                tmpFile.delete()
                error("Контрольная сумма SHA-256 не совпала! Установка заблокирована.")
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                val settingsIntent = Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(settingsIntent) }
                error("Разрешите установку приложений из этого источника в открывшихся настройках и нажмите «Установить» ещё раз.")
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
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { e ->
                tmpFile.delete()
                AppResult.Error(AppError.Unknown(e.message ?: "Ошибка установки обновления", e))
            },
        )
    }

    private fun fetchText(url: String): String? = runCatching {
        val req = Request.Builder().url(url).build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body.string() else null
        }
    }.getOrNull()
}
