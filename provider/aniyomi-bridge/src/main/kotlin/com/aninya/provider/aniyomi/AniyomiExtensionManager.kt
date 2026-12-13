package com.aninya.provider.aniyomi

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.ApplicationScope
import com.aninya.core.common.IoDispatcher
import com.aninya.core.datastore.SettingsRepository
import com.aninya.provider.api.AnimeProvider
import com.aninya.provider.api.AvailableExtension
import com.aninya.provider.api.ExtensionManager
import com.aninya.provider.api.ExtensionRepo
import com.aninya.provider.api.InstalledExtension
import dagger.hilt.android.qualifiers.ApplicationContext
import dalvik.system.PathClassLoader
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class RepoExtensionIndexDto(
    val name: String = "",
    val pkg: String = "",
    val apk: String = "",
    val lang: String = "all",
    val code: Int = 0,
    val version: String = "",
    val nsfw: Int = 0,
    val sources: List<RepoSourceDto> = emptyList(),
)

@Serializable
internal data class RepoSourceDto(
    val name: String = "",
    val lang: String = "",
    val id: String = "",
    val baseUrl: String = "",
)

/**
 * Полноценный менеджер APK-расширений Aniyomi для `full`-флейвора AniNya:
 * - Загружает и парсит сторонние `index.min.json` репозитории (например, yuzono/anime-repo).
 * - Сканирует установленные пакеты с `tachiyomi.animeextension` и проверяет SHA-256 подпись APK.
 * - Загружает только доверенные расширения через `PathClassLoader` и инжектирует единый OkHttpClient.
 */
@Singleton
class AniyomiExtensionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val settingsRepository: SettingsRepository,
    private val bridgeInitializer: AniyomiBridgeInitializer,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val applicationScope: CoroutineScope,
) : ExtensionManager {

    override val isSupported: Boolean = true

    private val _repos = MutableStateFlow<List<ExtensionRepo>>(emptyList())
    override val repos: StateFlow<List<ExtensionRepo>> = _repos.asStateFlow()

    private val _installedExtensions = MutableStateFlow<List<InstalledExtension>>(emptyList())
    override val installedExtensions: StateFlow<List<InstalledExtension>> = _installedExtensions.asStateFlow()

    private val _availableExtensions = MutableStateFlow<List<AvailableExtension>>(emptyList())
    override val availableExtensions: StateFlow<List<AvailableExtension>> = _availableExtensions.asStateFlow()

    private val _activeProviders = MutableStateFlow<List<AnimeProvider>>(emptyList())
    override val activeProviders: StateFlow<List<AnimeProvider>> = _activeProviders.asStateFlow()

    init {
        settingsRepository.userPreferences
            .onEach { prefs ->
                _repos.value = prefs.extensionRepoUrls.map { parseRepoMeta(it) }
                refreshInstalledWithTrusted(prefs.trustedExtensionSignatures)
            }
            .launchIn(applicationScope)

        applicationScope.launch {
            refreshRepos()
        }
    }

    override suspend fun addRepo(indexUrl: String): AppResult<ExtensionRepo> {
        val clean = normalizeIndexUrl(indexUrl)
            ?: return AppResult.Error(AppError.Parsing("Некорректный URL репозитория (ожидается https://.../index.min.json)"))

        val repo = parseRepoMeta(clean)
        val probe = fetchRepoIndex(repo)
        if (probe is AppResult.Error) return probe

        settingsRepository.addExtensionRepoUrl(clean)
        refreshRepos()
        return AppResult.Success(repo)
    }

    override suspend fun removeRepo(indexUrl: String) {
        settingsRepository.removeExtensionRepoUrl(indexUrl)
        refreshRepos()
    }

    override suspend fun refreshRepos(): AppResult<List<AvailableExtension>> = withContext(ioDispatcher) {
        val currentRepos = settingsRepository.userPreferences.first().extensionRepoUrls.map(::parseRepoMeta)
        _repos.value = currentRepos
        if (currentRepos.isEmpty()) {
            _availableExtensions.value = emptyList()
            return@withContext AppResult.Success(emptyList())
        }

        val combined = mutableListOf<AvailableExtension>()
        var lastError: AppError? = null
        for (repo in currentRepos) {
            when (val res = fetchRepoIndex(repo)) {
                is AppResult.Success -> combined += res.data
                is AppResult.Error -> lastError = res.error
            }
        }
        val deduplicated = combined
            .distinctBy { it.pkg }
            .sortedWith(compareBy<AvailableExtension> { if (it.lang == "ru") 0 else if (it.lang == "all") 1 else 2 }.thenBy { it.name })
        _availableExtensions.value = deduplicated

        if (deduplicated.isEmpty() && lastError != null) {
            AppResult.Error(lastError)
        } else {
            AppResult.Success(deduplicated)
        }
    }

    override suspend fun refreshInstalled() {
        val trusted = settingsRepository.userPreferences.first().trustedExtensionSignatures
        refreshInstalledWithTrusted(trusted)
    }

    override suspend fun trustExtension(pkg: String, signatureSha256: String) {
        settingsRepository.trustExtensionSignature(pkg, signatureSha256)
    }

    override suspend fun untrustExtension(pkg: String) {
        settingsRepository.untrustExtensionSignature(pkg)
    }

    override suspend fun downloadExtensionApk(ext: AvailableExtension): AppResult<File> = withContext(ioDispatcher) {
        runCatching {
            val dir = File(context.cacheDir, "extensions").apply { mkdirs() }
            val safeName = ext.apk.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val targetFile = File(dir, safeName)
            val request = Request.Builder()
                .url(ext.apkUrl)
                .header("User-Agent", "AniNya-Android/0.1")
                .get()
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code} при скачивании ${ext.apk}")
                }
                response.body.byteStream().use { input ->
                    targetFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            targetFile
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Network(it.message ?: "Не удалось скачать APK расширения", it)) },
        )
    }

    override fun triggerInstallApk(apkFile: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        true
    }.onFailure { err ->
        Log.e(TAG, "Failed to launch APK installer", err)
    }.getOrDefault(false)

    override fun triggerUninstallPackage(pkg: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    private suspend fun refreshInstalledWithTrusted(
        trustedMap: Map<String, String>,
    ) = withContext(ioDispatcher) {
        bridgeInitializer.ensureInitialized()
        val pm = context.packageManager
        val packages = queryInstalledPackages(pm)

        val installedList = mutableListOf<InstalledExtension>()
        val providers = mutableListOf<AnimeProvider>()

        for (pkgInfo in packages) {
            val appInfo = pkgInfo.applicationInfo ?: continue
            val meta = appInfo.metaData ?: continue
            val extClassRaw = meta.getString(METADATA_EXT_CLASS) ?: continue
            val pkg = pkgInfo.packageName
            val label = pm.getApplicationLabel(appInfo).toString().removePrefix("Aniyomi: ").trim()
            val versionName = pkgInfo.versionName ?: "0"
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            val lang = pkg.substringAfter("animeextension.", "").substringBefore(".", "all")
            val signatureSha256 = computeSignatureSha256(pkgInfo)
            val isTrusted = signatureSha256.isNotEmpty() && trustedMap[pkg] == signatureSha256

            if (!isTrusted) {
                installedList += InstalledExtension(
                    pkg = pkg,
                    name = label,
                    versionName = versionName,
                    versionCode = versionCode,
                    lang = lang,
                    signatureSha256 = signatureSha256,
                    isTrusted = false,
                )
                continue
            }

            val loaded = loadSourcesFromApk(pkg, appInfo.sourceDir, appInfo.nativeLibraryDir, extClassRaw)
            loaded.fold(
                onSuccess = { loadedSources ->
                    val adapters = loadedSources.map { src ->
                        AniyomiExtensionAdapter(pkg = pkg, source = src, ioDispatcher = ioDispatcher)
                    }
                    providers += adapters
                    installedList += InstalledExtension(
                        pkg = pkg,
                        name = label,
                        versionName = versionName,
                        versionCode = versionCode,
                        lang = lang,
                        signatureSha256 = signatureSha256,
                        isTrusted = true,
                        sourceNames = loadedSources.map { it.name },
                    )
                },
                onFailure = { err ->
                    Log.w(TAG, "Failed to load extension $pkg", err)
                    installedList += InstalledExtension(
                        pkg = pkg,
                        name = label,
                        versionName = versionName,
                        versionCode = versionCode,
                        lang = lang,
                        signatureSha256 = signatureSha256,
                        isTrusted = true,
                        loadError = err.message ?: err.javaClass.simpleName,
                    )
                },
            )
        }

        _installedExtensions.value = installedList.sortedBy { it.name }
        _activeProviders.value = providers
    }

    private fun loadSourcesFromApk(
        pkg: String,
        apkPath: String,
        nativeLibDir: String?,
        extClassRaw: String,
    ): Result<List<AnimeCatalogueSource>> = runCatching {
        val loader = PathClassLoader(apkPath, nativeLibDir, context.classLoader)
        val classNames = extClassRaw.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val result = mutableListOf<AnimeCatalogueSource>()

        for (rawName in classNames) {
            val fullName = if (rawName.startsWith('.')) pkg + rawName else rawName
            val clazz = Class.forName(fullName, false, loader)
            val instance = clazz.getDeclaredConstructor().newInstance()
            when (instance) {
                is AnimeCatalogueSource -> result += instance
                is AnimeSourceFactory -> {
                    instance.createSources().filterIsInstance<AnimeCatalogueSource>().forEach { result += it }
                }
            }
        }
        result
    }

    private suspend fun fetchRepoIndex(repo: ExtensionRepo): AppResult<List<AvailableExtension>> = withContext(ioDispatcher) {
        val request = Request.Builder()
            .url(repo.indexUrl)
            .header("Accept", "application/json")
            .header("User-Agent", "AniNya-Android/0.1")
            .get()
            .build()

        runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code} при чтении ${repo.indexUrl}")
                }
                val body = response.body.string()
                parseRepoIndexJson(json, body, repo.baseUrl)
            }
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Network(it.message ?: "Ошибка загрузки репозитория", it)) },
        )
    }

    private fun queryInstalledPackages(pm: PackageManager): List<PackageInfo> {
        val flags = PackageManager.GET_META_DATA or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(flags)
            }
        }.getOrDefault(emptyList())
    }

    private fun computeSignatureSha256(pkgInfo: PackageInfo): String {
        val bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures?.firstOrNull()?.toByteArray()
        } ?: return ""
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "AniyomiExtMgr"
        private const val METADATA_EXT_CLASS = "tachiyomi.animeextension.class"

        internal fun normalizeIndexUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) return null
            return if (trimmed.endsWith(".json")) trimmed else "${trimmed.trimEnd('/')}/index.min.json"
        }

        internal fun parseRepoMeta(indexUrl: String): ExtensionRepo {
            val baseUrl = indexUrl.substringBeforeLast('/')
            val label = runCatching {
                val uri = java.net.URI(indexUrl)
                val pathParts = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
                if (uri.host?.contains("githubusercontent") == true && pathParts.size >= 2) {
                    "${pathParts[0]}/${pathParts[1]}"
                } else {
                    uri.host ?: indexUrl
                }
            }.getOrDefault(indexUrl)
            return ExtensionRepo(indexUrl = indexUrl, baseUrl = baseUrl, label = label)
        }

        internal fun parseRepoIndexJson(
            json: Json,
            rawJson: String,
            repoBaseUrl: String,
        ): List<AvailableExtension> {
            val items = json.decodeFromString<List<RepoExtensionIndexDto>>(rawJson)
            return items.mapNotNull { dto ->
                if (dto.pkg.isBlank() || dto.apk.isBlank()) return@mapNotNull null
                val cleanName = dto.name.removePrefix("Aniyomi: ").trim().ifBlank { dto.pkg }
                AvailableExtension(
                    name = cleanName,
                    pkg = dto.pkg,
                    apk = dto.apk,
                    lang = dto.lang.lowercase(),
                    version = dto.version,
                    versionCode = dto.code,
                    nsfw = dto.nsfw == 1,
                    repoBaseUrl = repoBaseUrl,
                    iconUrl = "$repoBaseUrl/icon/${dto.pkg}.png",
                    apkUrl = "$repoBaseUrl/apk/${dto.apk}",
                    sourcesCount = dto.sources.size.coerceAtLeast(1),
                )
            }
        }
    }
}
