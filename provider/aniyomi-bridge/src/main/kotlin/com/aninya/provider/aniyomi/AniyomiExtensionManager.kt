package com.aninya.provider.aniyomi

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import androidx.core.content.FileProvider
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import androidx.preference.TwoStatePreference
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.ApplicationScope
import com.aninya.core.common.IoDispatcher
import com.aninya.core.database.dao.SourceMappingDao
import com.aninya.core.datastore.SettingsRepository
import com.aninya.provider.api.AnimeProvider
import com.aninya.provider.api.AvailableExtension
import com.aninya.provider.api.ExtensionManager
import com.aninya.provider.api.ExtensionPrefItem
import com.aninya.provider.api.ExtensionRepo
import com.aninya.provider.api.InstalledExtension
import dagger.hilt.android.qualifiers.ApplicationContext
import dalvik.system.PathClassLoader
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.aninya.provider.api.BrowseAnimeItem
import com.aninya.provider.api.BrowseMode
import com.aninya.provider.api.BrowsePage
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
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
 * - Загружает и парсит пользовательские `index.min.json` репозитории расширений (только HTTPS).
 * - Сканирует установленные пакеты с `tachiyomi.animeextension` и проверяет SHA-256 подпись APK.
 * - Кэширует `PathClassLoader` по (pkg, versionCode, signature) без утечек памяти, под Mutex.
 * - Поддерживает настройки расширений (`ConfigurableAnimeSource`) поверх `SharedPreferences` (`source_<id>`).
 * - Поддерживает прямой обзор источников (`browseSource`) и автоочистку привязок `SourceMappingDao`.
 */
@Singleton
class AniyomiExtensionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val settingsRepository: SettingsRepository,
    private val mappingDao: javax.inject.Provider<SourceMappingDao>,
    private val profiles: com.aninya.core.common.LocalProfiles,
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

    private data class LoadedExtensionCache(
        val versionCode: Long,
        val signatureSha256: String,
        val sources: List<AnimeCatalogueSource>,
        val adapters: List<AniyomiExtensionAdapter>,
    )

    private val refreshMutex = Mutex()
    private val prefUpdateMutex = Mutex()
    private val loadedCache = ConcurrentHashMap<String, LoadedExtensionCache>()

    init {
        settingsRepository.userPreferences
            .map { it.extensionRepoUrls to it.trustedExtensionSignatures }
            .distinctUntilChanged()
            .onEach { (repoUrls, trustedSignatures) ->
                _repos.value = repoUrls.map { parseRepoMeta(it) }
                refreshInstalledWithTrusted(trustedSignatures)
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
        // При совпадении pkg в разных репозиториях выбираем самую свежую версию (maxBy versionCode).
        val deduplicated = combined
            .groupBy { it.pkg }
            .values
            .mapNotNull { group -> group.maxByOrNull { it.versionCode } }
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
        val removed = loadedCache.remove(pkg)
        if (removed != null) {
            clearProviderMappings(removed.adapters.map { it.id })
        }
        settingsRepository.untrustExtensionSignature(pkg)
    }

    override suspend fun downloadExtensionApk(ext: AvailableExtension): AppResult<File> = withContext(ioDispatcher) {
        val dir = File(context.cacheDir, "extensions").apply { mkdirs() }
        val rawBase = ext.apk.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trimStart('.')
            .takeIf { it.isNotBlank() && it != "." && it != ".." }
            ?: "ext_${ext.pkg.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.apk"
        val safeName = if (rawBase.endsWith(".apk", ignoreCase = true)) rawBase else "$rawBase.apk"
        val canonicalDir = dir.canonicalFile
        val targetFile = File(canonicalDir, safeName).canonicalFile
        if (targetFile.parentFile != canonicalDir) {
            return@withContext AppResult.Error(AppError.Parsing("Некорректное имя файла APK: ${ext.apk}"))
        }
        val partFile = File(canonicalDir, "$safeName.part")
        try {
            val parsedUrl = ext.apkUrl.toHttpUrlOrNull()
                ?: return@withContext AppResult.Error(AppError.Parsing("Некорректный URL APK: ${ext.apkUrl}"))
            if (!parsedUrl.isHttps) {
                return@withContext AppResult.Error(AppError.Parsing("Скачивание APK разрешено только по HTTPS: ${ext.apkUrl}"))
            }
            val request = Request.Builder()
                .url(parsedUrl)
                .header("User-Agent", "AniNya-Android/0.6")
                .get()
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code} при скачивании ${ext.apk}")
                }
                response.body.byteStream().use { input ->
                    partFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            if (!partFile.exists() || partFile.length() == 0L) {
                throw IllegalStateException("Скачанный APK пуст")
            }
            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
            AppResult.Success(targetFile)
        } catch (ce: CancellationException) {
            partFile.delete()
            throw ce
        } catch (e: Exception) {
            partFile.delete()
            AppResult.Error(AppError.Network(e.message ?: "Не удалось скачать APK расширения", e))
        }
    }

    override fun triggerInstallApk(apkFile: File): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return@runCatching false
        }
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

    override suspend fun browseSource(
        packageName: String,
        mode: BrowseMode,
        query: String,
        page: Int,
    ): AppResult<BrowsePage> = withContext(ioDispatcher) {
        val cached = loadedCache[packageName]
            ?: return@withContext AppResult.Error(
                AppError.ProviderUnavailable(
                    providerId = "aniyomi:$packageName",
                    message = "Расширение не активно или не загружено",
                ),
            )
        val source = cached.sources.firstOrNull()
            ?: return@withContext AppResult.Error(
                AppError.ProviderUnavailable(
                    providerId = "aniyomi:$packageName",
                    message = "В расширении не найдено доступных источников",
                ),
            )
        val httpBaseUrl = (source as? AnimeHttpSource)?.baseUrl.orEmpty()
        val safePage = page.coerceAtLeast(1)
        try {
            val animesPage = withTimeout(BROWSE_TIMEOUT_MS) {
                when (mode) {
                    BrowseMode.POPULAR -> source.getPopularAnime(safePage)
                    BrowseMode.LATEST -> {
                        if (source.supportsLatest) {
                            source.getLatestUpdates(safePage)
                        } else {
                            source.getPopularAnime(safePage)
                        }
                    }
                    BrowseMode.SEARCH -> {
                        val trimmed = query.trim()
                        if (trimmed.isEmpty()) {
                            source.getPopularAnime(safePage)
                        } else {
                            val filters = runCatching { source.getFilterList() }.getOrDefault(AnimeFilterList())
                            source.getSearchAnime(safePage, trimmed, filters)
                        }
                    }
                }
            }
            val items = animesPage.animes.mapNotNull { anime ->
                val url = anime.url.trim()
                val title = anime.title.trim()
                if (url.isEmpty() || title.isEmpty()) return@mapNotNull null
                BrowseAnimeItem(
                    title = title,
                    url = url,
                    posterUrl = resolveBrowsePosterUrl(anime.thumbnail_url, httpBaseUrl),
                    sourcePackage = packageName,
                    sourceName = source.name,
                )
            }
            AppResult.Success(BrowsePage(items = items, hasNextPage = animesPage.hasNextPage))
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Log.w(TAG, "Failed to browse source $packageName ($mode, page=$safePage)", err)
            AppResult.Error(
                AppError.ProviderUnavailable(
                    providerId = "aniyomi:$packageName:${source.id}",
                    message = "Ошибка обзора ${source.name}: ${err.message ?: err.javaClass.simpleName}",
                    cause = err,
                ),
            )
        }
    }

    private fun themedPreferenceContext(): Context =
        ContextThemeWrapper(context, R.style.Theme_AniyomiBridge_Preferences)

    // The extension API requires an AndroidX PreferenceScreen. This bridge runs outside a
    // PreferenceFragmentCompat, so the fragment-owned manager is unavailable here.
    @SuppressLint("RestrictedApi")
    private fun sourceScreen(themedContext: Context, sourceId: Long, source: ConfigurableAnimeSource): PreferenceScreen {
        val manager = PreferenceManager(themedContext)
        manager.sharedPreferencesName = "source_$sourceId"
        return manager.createPreferenceScreen(themedContext).also { source.setupPreferenceScreen(it) }
    }

    override suspend fun getExtensionPreferences(pkg: String): List<ExtensionPrefItem> = withContext(Dispatchers.Main) {
        val cached = loadedCache[pkg] ?: return@withContext emptyList()
        val themedCtx = themedPreferenceContext()
        val items = mutableListOf<ExtensionPrefItem>()
        for (src in cached.sources) {
            val configurable = src as? ConfigurableAnimeSource ?: continue
            runCatching {
                val screen = sourceScreen(themedCtx, src.id, configurable)
                val prefs = context.getSharedPreferences("source_${src.id}", Context.MODE_PRIVATE)
                collectPreferences(src.id, screen, prefs, items)
            }.onFailure { err ->
                Log.w(TAG, "Failed to inspect preferences for ${src.name}", err)
            }
        }
        items
    }

    override suspend fun updateExtensionPreference(pkg: String, sourceId: Long, key: String, value: Any?) {
        prefUpdateMutex.withLock {
            val shouldPersist = withContext(Dispatchers.Main) {
                val cached = loadedCache[pkg]
                val src = cached?.sources?.firstOrNull { it.id == sourceId } as? ConfigurableAnimeSource
                var accepted = true
                if (src != null) {
                    val themedCtx = themedPreferenceContext()
                    runCatching {
                        val screen = sourceScreen(themedCtx, sourceId, src)
                        val pref = screen.findPreference<Preference>(key)
                        val listener = pref?.onPreferenceChangeListener
                        if (listener != null) {
                            accepted = listener.onPreferenceChange(pref, value)
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "Preference change listener failed for $pkg/$key", err)
                    }
                }
                if (accepted) {
                    val prefs = context.getSharedPreferences("source_$sourceId", Context.MODE_PRIVATE)
                    prefs.edit().apply {
                        when (value) {
                            is Boolean -> putBoolean(key, value)
                            is String -> putString(key, value)
                            is Set<*> -> putStringSet(key, value.mapNotNull { it?.toString() }.toSet())
                            null -> remove(key)
                            else -> putString(key, value.toString())
                        }
                    }.apply()
                }
                accepted
            }
            if (shouldPersist) {
                // Сбрасываем кэш экземпляра расширения, чтобы новый домен/зеркало/хостер сразу подхватились.
                loadedCache.remove(pkg)
                refreshInstalled()
            }
        }
    }

    private suspend fun clearProviderMappings(providerIds: List<String>) {
        if (providerIds.isEmpty()) return
        withContext(ioDispatcher) {
            // Extensions are shared across profiles. A singleton must never capture
            // the first profile’s DAO and use it after another profile is selected.
            for (profile in profiles.list()) {
                val dao = profiles.forProfile(profile.id) { mappingDao.get() } ?: continue
                for (providerId in providerIds) {
                    runCatching { dao.deleteByProvider(providerId) }
                        .onFailure { err -> Log.w(TAG, "Failed to clear mappings for $providerId", err) }
                }
            }
        }
    }

    private fun resolveBrowsePosterUrl(raw: String?, baseUrl: String): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            baseUrl.isNotBlank() -> "${baseUrl.trimEnd('/')}/${trimmed.trimStart('/')}"
            else -> trimmed
        }
    }

    private fun collectPreferences(
        sourceId: Long,
        group: PreferenceGroup,
        prefs: android.content.SharedPreferences,
        out: MutableList<ExtensionPrefItem>,
    ) {
        for (i in 0 until group.preferenceCount) {
            val pref = group.getPreference(i)
            if (pref is PreferenceGroup) {
                collectPreferences(sourceId, pref, prefs, out)
                continue
            }
            val key = pref.key?.takeIf { it.isNotBlank() } ?: continue
            val title = pref.title?.toString()?.takeIf { it.isNotBlank() } ?: key
            val summary = pref.summary?.toString()?.takeIf { it.isNotBlank() && it != "%s" }
            when (pref) {
                is TwoStatePreference -> {
                    val checked = if (prefs.contains(key)) prefs.getBoolean(key, pref.isChecked) else pref.isChecked
                    out += ExtensionPrefItem.SwitchPref(sourceId, key, title, summary, checked)
                }
                is EditTextPreference -> {
                    val value = prefs.getString(key, pref.text.orEmpty()).orEmpty()
                    out += ExtensionPrefItem.TextPref(sourceId, key, title, summary, value)
                }
                is ListPreference -> {
                    val entries = pref.entries?.map { it.toString() }.orEmpty()
                    val values = pref.entryValues?.map { it.toString() }.orEmpty()
                    val pairs = values.mapIndexed { idx, v -> v to (entries.getOrNull(idx) ?: v) }
                    val selected = prefs.getString(key, pref.value ?: values.firstOrNull().orEmpty()).orEmpty()
                    out += ExtensionPrefItem.ListPref(sourceId, key, title, summary, selected, pairs)
                }
                is MultiSelectListPreference -> {
                    val entries = pref.entries?.map { it.toString() }.orEmpty()
                    val values = pref.entryValues?.map { it.toString() }.orEmpty()
                    val pairs = values.mapIndexed { idx, v -> v to (entries.getOrNull(idx) ?: v) }
                    val selected = prefs.getStringSet(key, pref.values).orEmpty().toSet()
                    out += ExtensionPrefItem.MultiSelectPref(sourceId, key, title, summary, selected, pairs)
                }
            }
        }
    }

    private suspend fun refreshInstalledWithTrusted(
        trustedMap: Map<String, String>,
    ) = withContext(ioDispatcher) {
        refreshMutex.withLock {
            bridgeInitializer.ensureInitialized()
            val pm = context.packageManager
            val packages = queryInstalledPackages(pm)

            val installedList = mutableListOf<InstalledExtension>()
            val providers = mutableListOf<AnimeProvider>()
            val seenTrustedPkgs = mutableSetOf<String>()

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
                    val removed = loadedCache.remove(pkg)
                    if (removed != null) {
                        clearProviderMappings(removed.adapters.map { it.id })
                    }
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

                seenTrustedPkgs += pkg
                val cached = loadedCache[pkg]
                if (cached != null &&
                    cached.versionCode == versionCode &&
                    cached.signatureSha256 == signatureSha256
                ) {
                    providers += cached.adapters
                    installedList += InstalledExtension(
                        pkg = pkg,
                        name = label,
                        versionName = versionName,
                        versionCode = versionCode,
                        lang = lang,
                        signatureSha256 = signatureSha256,
                        isTrusted = true,
                        sourceNames = cached.sources.map { it.name },
                        isConfigurable = cached.sources.any { it is ConfigurableAnimeSource },
                    )
                    continue
                }

                val loaded = loadSourcesFromApk(pkg, appInfo.sourceDir, appInfo.nativeLibraryDir, extClassRaw)
                loaded.fold(
                    onSuccess = { loadedSources ->
                        val adapters = loadedSources.map { src ->
                            AniyomiExtensionAdapter(pkg = pkg, source = src, ioDispatcher = ioDispatcher)
                        }
                        loadedCache[pkg] = LoadedExtensionCache(
                            versionCode = versionCode,
                            signatureSha256 = signatureSha256,
                            sources = loadedSources,
                            adapters = adapters,
                        )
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
                            isConfigurable = loadedSources.any { it is ConfigurableAnimeSource },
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

            // Удаляем из кэша удалённые с устройства расширения и очищаем их привязки в БД.
            val stalePkgs = loadedCache.keys.filter { it !in seenTrustedPkgs }
            val removedProviderIds = mutableListOf<String>()
            for (stalePkg in stalePkgs) {
                loadedCache.remove(stalePkg)?.adapters?.forEach { adapter ->
                    removedProviderIds += adapter.id
                }
            }
            if (removedProviderIds.isNotEmpty()) {
                clearProviderMappings(removedProviderIds)
            }
            _installedExtensions.value = installedList.sortedBy { it.name }
            _activeProviders.value = providers
        }
    }

    private fun loadSourcesFromApk(
        pkg: String,
        apkPath: String,
        nativeLibDir: String?,
        extClassRaw: String,
    ): Result<List<AnimeCatalogueSource>> = runCatching {
        val loader = ChildFirstPathClassLoader(apkPath, nativeLibDir, context.classLoader)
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

    /**
     * Child-first ClassLoader для расширений Aniyomi (как в Mihon/Aniyomi):
     * общие системные и хост-API (`eu.kanade.tachiyomi.animesource.*`, `Injekt`, `OkHttp`, `Jsoup`, `Kotlin`)
     * делегируются родительскому ClassLoader хоста, а все собственные и R8-обфусцированные классы
     * расширения (включая корневой пакет `a`, `i`, `m`, ...) загружаются сначала из APK расширения,
     * что полностью исключает коллизии имён с R8-сборкой хост-приложения.
     */
    private class ChildFirstPathClassLoader(
        dexPath: String,
        librarySearchPath: String?,
        parent: ClassLoader,
    ) : PathClassLoader(dexPath, librarySearchPath, parent) {

        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            findLoadedClass(name)?.let { return it }
            if (isParentFirstPackage(name)) {
                return super.loadClass(name, resolve)
            }
            return try {
                findClass(name)
            } catch (_: ClassNotFoundException) {
                super.loadClass(name, resolve)
            }
        }

        private fun isParentFirstPackage(name: String): Boolean =
            name.startsWith("java.") ||
                name.startsWith("javax.") ||
                name.startsWith("android.") ||
                name.startsWith("androidx.") ||
                name.startsWith("dalvik.") ||
                name.startsWith("org.xml.") ||
                name.startsWith("org.w3c.") ||
                name.startsWith("org.json.") ||
                name.startsWith("kotlin.") ||
                name.startsWith("kotlinx.") ||
                name.startsWith("eu.kanade.tachiyomi.animesource.") ||
                name.startsWith("eu.kanade.tachiyomi.network.") ||
                name.startsWith("eu.kanade.tachiyomi.util.") ||
                name == "eu.kanade.tachiyomi.AppInfo" ||
                name.startsWith("uy.kohesive.injekt.") ||
                name.startsWith("okhttp3.") ||
                name.startsWith("okio.") ||
                name.startsWith("org.jsoup.") ||
                name.startsWith("rx.")
    }

    private suspend fun fetchRepoIndex(repo: ExtensionRepo): AppResult<List<AvailableExtension>> = withContext(ioDispatcher) {
        try {
            val parsedUrl = repo.indexUrl.toHttpUrlOrNull()
                ?: return@withContext AppResult.Error(AppError.Parsing("Некорректный URL репозитория: ${repo.indexUrl}"))
            if (!parsedUrl.isHttps) {
                return@withContext AppResult.Error(AppError.Parsing("Поддерживаются только HTTPS-репозитории: ${repo.indexUrl}"))
            }
            val request = Request.Builder()
                .url(parsedUrl)
                .header("Accept", "application/json")
                .header("User-Agent", "AniNya-Android/0.5")
                .get()
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code} при чтении ${repo.indexUrl}")
                }
                val body = response.body.string()
                AppResult.Success(parseRepoIndexJson(json, body, repo.baseUrl))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppResult.Error(AppError.Network(e.message ?: "Ошибка загрузки репозитория", e))
        }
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
        private const val BROWSE_TIMEOUT_MS = 25_000L

        internal fun normalizeIndexUrl(raw: String): String? {
            val trimmed = raw.trim()
            val parsed = trimmed.toHttpUrlOrNull() ?: return null
            if (!parsed.scheme.equals("https", ignoreCase = true)) return null
            if (parsed.encodedPath.endsWith(".json", ignoreCase = true)) return trimmed
            val builder = parsed.newBuilder()
            val cleanPath = parsed.encodedPath.trimEnd('/')
            builder.encodedPath("$cleanPath/index.min.json")
            return builder.build().toString()
        }

        internal fun parseRepoMeta(indexUrl: String): ExtensionRepo {
            val parsed = indexUrl.toHttpUrlOrNull()
            val baseUrl = if (parsed != null) {
                val pathWithoutFile = parsed.encodedPath.substringBeforeLast('/', "")
                "${parsed.scheme}://${parsed.host}${if (parsed.port != okhttp3.HttpUrl.defaultPort(parsed.scheme)) ":${parsed.port}" else ""}$pathWithoutFile"
            } else {
                indexUrl.substringBeforeLast('/')
            }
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
