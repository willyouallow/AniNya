package com.aninya.app.updater

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import android.content.Context
import android.content.Intent
import android.os.Build
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import kotlinx.coroutines.ensureActive
import androidx.core.content.FileProvider
import androidx.core.net.toUri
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
                AppError.Unknown(appText(TextRes.string.aninya_enter_a_github_repository_in_owner_repo)),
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
                        AppError.Network(appText(TextRes.string.aninya_no_releases_have_been_published_in_yet, slug)),
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Error(
                        AppError.Network(appText(TextRes.string.aninya_github_api_returned_http, resp.code)),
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
                AppError.Unknown(appText(TextRes.string.aninya_release_has_no_apk_for, release.tagName, Build.SUPPORTED_ABIS.firstOrNull().orEmpty())),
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
            onFailure = { e -> AppResult.Error(AppError.Network(appText(TextRes.string.aninya_could_not_check_for_updates, e.message), e)) },
        )
    }

    override suspend fun downloadAndInstall(
        update: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): AppResult<Unit> = withContext(ioDispatcher) {
        if (update.expectedSha256.isNullOrBlank()) {
            return@withContext AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_the_release_has_no_sha_256_checksum)))
        }
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeName = update.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val targetFile = File(updatesDir, safeName)
        val tmpFile = File(updatesDir, "${java.util.UUID.randomUUID()}.apk")

        runCatching {
            val request = Request.Builder().url(update.apkDownloadUrl).build()
            val actualSha256 = okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error(appText(TextRes.string.aninya_could_not_download_the_apk_http, resp.code))
                }
                val body = resp.body
                val total = body.contentLength().takeIf { it > 0L } ?: update.apkSizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(32 * 1024)
                var downloaded = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { out ->
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            require(update.apkSizeBytes <= 0 || downloaded + read <= update.apkSizeBytes) {
                                appText(TextRes.string.invalid_apk)
                            }
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, total)
                        }
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }

            if (!actualSha256.equals(update.expectedSha256, ignoreCase = true)) {
                tmpFile.delete()
                error(appText(TextRes.string.aninya_sha_256_checksum_mismatch_installation_was_blocked))
            }

            require(matchesInstalledPackage(tmpFile)) { appText(TextRes.string.invalid_apk) }
            ensureActive()
            java.nio.file.Files.move(
                tmpFile.toPath(), targetFile.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )

            if (!context.packageManager.canRequestPackageInstalls()) {
                val settingsIntent = Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    "package:${context.packageName}".toUri(),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(settingsIntent) }
                error(appText(TextRes.string.aninya_allow_installation_from_this_source_in_settings))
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
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppResult.Error(AppError.Unknown(e.message ?: appText(TextRes.string.aninya_could_not_install_the_update), e))
            },
        )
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

    private fun fetchText(url: String): String? = runCatching {
        val req = Request.Builder().url(url).build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body.string() else null
        }
    }.getOrNull()
}
