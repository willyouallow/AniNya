package com.aninya.provider.api

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class ExtensionRepo(
    val indexUrl: String,
    val baseUrl: String,
    val label: String,
)

data class AvailableExtension(
    val name: String,
    val pkg: String,
    val apk: String,
    val lang: String,
    val version: String,
    val versionCode: Int,
    val nsfw: Boolean,
    val repoBaseUrl: String,
    val iconUrl: String,
    val apkUrl: String,
    val sourcesCount: Int,
)

data class InstalledExtension(
    val pkg: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val lang: String,
    val signatureSha256: String,
    val isTrusted: Boolean,
    val sourceNames: List<String> = emptyList(),
    val isConfigurable: Boolean = false,
    val loadError: String? = null,
)

sealed interface ExtensionPrefItem {
    val sourceId: Long
    val key: String
    val title: String
    val summary: String?

    data class SwitchPref(
        override val sourceId: Long,
        override val key: String,
        override val title: String,
        override val summary: String?,
        val checked: Boolean,
    ) : ExtensionPrefItem

    data class TextPref(
        override val sourceId: Long,
        override val key: String,
        override val title: String,
        override val summary: String?,
        val value: String,
    ) : ExtensionPrefItem

    data class ListPref(
        override val sourceId: Long,
        override val key: String,
        override val title: String,
        override val summary: String?,
        val selectedValue: String,
        val entries: List<Pair<String, String>>,
    ) : ExtensionPrefItem

    data class MultiSelectPref(
        override val sourceId: Long,
        override val key: String,
        override val title: String,
        override val summary: String?,
        val selectedValues: Set<String>,
        val entries: List<Pair<String, String>>,
    ) : ExtensionPrefItem
}

enum class BrowseMode {
    POPULAR,
    LATEST,
    SEARCH,
}

data class BrowseAnimeItem(
    val title: String,
    val url: String,
    val posterUrl: String?,
    val sourcePackage: String,
    val sourceName: String,
)

data class BrowsePage(
    val items: List<BrowseAnimeItem>,
    val hasNextPage: Boolean,
)

/**
 * Контракт менеджера APK-расширений Aniyomi.
 * В флейворе `full` реализован через `:provider:aniyomi-bridge` (PathClassLoader + SHA-256 trust),
 * в флейворе `store` привязан к `NoOpExtensionManager` без динамической загрузки кода.
 */
interface ExtensionManager {
    val isSupported: Boolean
    val repos: StateFlow<List<ExtensionRepo>>
    val installedExtensions: StateFlow<List<InstalledExtension>>
    val availableExtensions: StateFlow<List<AvailableExtension>>
    val activeProviders: StateFlow<List<AnimeProvider>>

    suspend fun addRepo(indexUrl: String): AppResult<ExtensionRepo>
    suspend fun removeRepo(indexUrl: String)
    suspend fun refreshRepos(): AppResult<List<AvailableExtension>>
    suspend fun refreshInstalled()
    suspend fun trustExtension(pkg: String, signatureSha256: String)
    suspend fun untrustExtension(pkg: String)
    suspend fun downloadExtensionApk(ext: AvailableExtension): AppResult<File>
    fun triggerInstallApk(apkFile: File): Boolean
    fun triggerUninstallPackage(pkg: String): Boolean
    suspend fun browseSource(
        packageName: String,
        mode: BrowseMode,
        query: String = "",
        page: Int = 1,
    ): AppResult<BrowsePage> = AppResult.Error(AppError.Unknown("Обзор источников недоступен в Store-сборке"))
    suspend fun getExtensionPreferences(pkg: String): List<ExtensionPrefItem> = emptyList()
    suspend fun updateExtensionPreference(pkg: String, sourceId: Long, key: String, value: Any?) = Unit
}

/**
 * Заглушка для `store`-флейвора (RuStore / F-Droid), гарантирующая отсутствие динамической загрузки APK.
 */
class NoOpExtensionManager : ExtensionManager {
    override val isSupported: Boolean = false
    override val repos: StateFlow<List<ExtensionRepo>> = MutableStateFlow(emptyList<ExtensionRepo>()).asStateFlow()
    override val installedExtensions: StateFlow<List<InstalledExtension>> =
        MutableStateFlow(emptyList<InstalledExtension>()).asStateFlow()
    override val availableExtensions: StateFlow<List<AvailableExtension>> =
        MutableStateFlow(emptyList<AvailableExtension>()).asStateFlow()
    override val activeProviders: StateFlow<List<AnimeProvider>> =
        MutableStateFlow(emptyList<AnimeProvider>()).asStateFlow()

    override suspend fun addRepo(indexUrl: String): AppResult<ExtensionRepo> =
        AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_extensions_are_disabled_in_the_store_edition)))

    override suspend fun removeRepo(indexUrl: String) = Unit

    override suspend fun refreshRepos(): AppResult<List<AvailableExtension>> =
        AppResult.Success(emptyList())

    override suspend fun refreshInstalled() = Unit
    override suspend fun trustExtension(pkg: String, signatureSha256: String) = Unit
    override suspend fun untrustExtension(pkg: String) = Unit

    override suspend fun downloadExtensionApk(ext: AvailableExtension): AppResult<File> =
        AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_extensions_are_disabled_in_the_store_edition)))

    override fun triggerInstallApk(apkFile: File): Boolean = false
    override fun triggerUninstallPackage(pkg: String): Boolean = false
}
