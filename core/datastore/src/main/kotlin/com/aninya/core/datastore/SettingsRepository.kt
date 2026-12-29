package com.aninya.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.AnimePlayerOverride
import com.aninya.core.model.DohProvider
import com.aninya.core.model.HwDecMode
import com.aninya.core.model.MirrorConfig
import com.aninya.core.model.NetworkSettings
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.SubAssOverrideMode
import com.aninya.core.model.ThemeMode
import com.aninya.core.model.ThemePalette
import com.aninya.core.model.UserPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

private val Context.aninyaDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "aninya_preferences",
)

class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secureTokenStore: SecureTokenStore,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        encodeDefaults = true
    }
    private val revisionCounter = AtomicLong(System.currentTimeMillis())

    private object Keys {
        val NETWORK_SETTINGS_JSON = stringPreferencesKey("network_settings_json")
        val DEVICE_PREFERENCES_JSON = stringPreferencesKey("user_preferences_json")
        val PROXY_CREDS_REVISION = longPreferencesKey("proxy_creds_revision")
        const val SECURE_PROXY_USERNAME = "proxy_username"
        const val SECURE_PROXY_PASSWORD = "proxy_password"
        const val SECURE_TORRSERVE_USER = "torrserve_username"
        const val SECURE_TORRSERVE_PASS = "torrserve_password"
    }

    private val userKey = stringPreferencesKey(secureTokenStore.profile.scopedName("user_preferences_json"))

    private fun readPreferences(prefs: Preferences): UserPreferences {
        val user = prefs[userKey]?.let { json.decodeFromString<UserPreferences>(it) } ?: UserPreferences()
        if (userKey == Keys.DEVICE_PREFERENCES_JSON) return user
        val device = prefs[Keys.DEVICE_PREFERENCES_JSON]?.let { json.decodeFromString<UserPreferences>(it) }
            ?: UserPreferences()
        return user.copy(
            trustedExtensionSignatures = device.trustedExtensionSignatures,
            extensionRepoUrls = device.extensionRepoUrls,
            githubUpdateRepo = device.githubUpdateRepo,
        )
    }

    val networkSettings: Flow<NetworkSettings> = context.aninyaDataStore.data
        .catch { e ->
            if (e is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw e
        }
        .map { prefs -> prefs[Keys.NETWORK_SETTINGS_JSON] to prefs[Keys.PROXY_CREDS_REVISION] }
        .distinctUntilChanged()
        .map { (raw, _) ->
            val decoded = raw?.let {
                runCatching { json.decodeFromString<NetworkSettings>(it) }.getOrNull()
            } ?: NetworkSettings()
            attachSecureProxyCredentials(decoded)
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val userPreferences: Flow<UserPreferences> = context.aninyaDataStore.data
        .catch { e ->
            if (e is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw e
        }
        .map { prefs ->
            runCatching { readPreferences(prefs) }.getOrDefault(UserPreferences())
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    private fun attachSecureProxyCredentials(settings: NetworkSettings): NetworkSettings {
        val storedUser = secureTokenStore.getSecret(Keys.SECURE_PROXY_USERNAME)
        val storedPass = secureTokenStore.getSecret(Keys.SECURE_PROXY_PASSWORD)
        // Плавная миграция: если ранее логин/пароль лежали в JSON, подхватываем их как fallback.
        val resolvedUser = storedUser ?: settings.proxy.username
        val resolvedPass = storedPass ?: settings.proxy.password
        return if (resolvedUser == settings.proxy.username && resolvedPass == settings.proxy.password) {
            settings
        } else {
            settings.copy(proxy = settings.proxy.copy(username = resolvedUser, password = resolvedPass))
        }
    }

    private fun persistProxyCredentials(proxy: ProxyConfig): Boolean {
        val saved = secureTokenStore.putSecrets(
            mapOf(
                Keys.SECURE_PROXY_USERNAME to proxy.username.takeIf { it.isNotBlank() },
                Keys.SECURE_PROXY_PASSWORD to proxy.password.takeIf { it.isNotBlank() },
            ),
        )
        return saved
    }

    private suspend fun updateNetworkSettings(transform: (NetworkSettings) -> NetworkSettings): Boolean {
        var success = false
        try {
            context.aninyaDataStore.edit { prefs ->
                val raw = prefs[Keys.NETWORK_SETTINGS_JSON]
                val currentDecoded = if (raw.isNullOrBlank()) {
                    NetworkSettings()
                } else {
                    runCatching { json.decodeFromString<NetworkSettings>(raw) }.getOrNull() ?: return@edit
                }
                val current = attachSecureProxyCredentials(currentDecoded)
                val updated = transform(current)
                val credentialsChanged = updated.proxy.username != current.proxy.username ||
                    updated.proxy.password != current.proxy.password
                val legacyCredentials = currentDecoded.proxy.username.isNotEmpty() || currentDecoded.proxy.password.isNotEmpty()
                if ((credentialsChanged || legacyCredentials) && !persistProxyCredentials(updated.proxy)) return@edit
                // Не храним учётные данные прокси в открытом DataStore JSON.
                val sanitized = updated.copy(proxy = updated.proxy.copy(username = "", password = ""))
                prefs[Keys.NETWORK_SETTINGS_JSON] = json.encodeToString(sanitized)
                prefs[Keys.PROXY_CREDS_REVISION] = System.currentTimeMillis()
                success = true
            }
        } catch (_: IOException) {
            return false
        }
        return success
    }

    suspend fun setDohProvider(provider: DohProvider, customUrl: String = ""): Boolean =
        updateNetworkSettings { it.copy(dohProvider = provider, customDohUrl = customUrl) }

    suspend fun setProxyConfig(proxy: ProxyConfig): Boolean =
        updateNetworkSettings { it.copy(proxy = proxy) }

    suspend fun setMirrorConfig(mirrors: MirrorConfig): Boolean =
        updateNetworkSettings { it.copy(mirrors = mirrors) }

    suspend fun updateUserPreferences(transform: (UserPreferences) -> UserPreferences) {
        context.aninyaDataStore.edit { prefs ->
            val current = runCatching { readPreferences(prefs) }.getOrNull() ?: return@edit
            val updated = transform(current)
            prefs[userKey] = json.encodeToString(updated)
            if (userKey != Keys.DEVICE_PREFERENCES_JSON && (
                updated.extensionRepoUrls != current.extensionRepoUrls ||
                    updated.trustedExtensionSignatures != current.trustedExtensionSignatures ||
                    updated.githubUpdateRepo != current.githubUpdateRepo
                )
            ) {
                val device = prefs[Keys.DEVICE_PREFERENCES_JSON]?.let { json.decodeFromString<UserPreferences>(it) }
                    ?: UserPreferences()
                prefs[Keys.DEVICE_PREFERENCES_JSON] = json.encodeToString(
                    device.copy(
                        extensionRepoUrls = updated.extensionRepoUrls,
                        trustedExtensionSignatures = updated.trustedExtensionSignatures,
                        githubUpdateRepo = updated.githubUpdateRepo,
                    ),
                )
            }
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) = updateUserPreferences { it.copy(themeMode = mode) }
    suspend fun setDynamicSystemColor(enabled: Boolean) = updateUserPreferences { it.copy(dynamicSystemColor = enabled) }
    suspend fun setOledDarkMode(enabled: Boolean) = updateUserPreferences { it.copy(oledDarkMode = enabled) }
    suspend fun setTrueAmoledBlack(enabled: Boolean) = updateUserPreferences { it.copy(trueAmoledBlack = enabled) }
    suspend fun setThemePalette(palette: ThemePalette) = updateUserPreferences { it.copy(themePalette = palette) }
    suspend fun setDynamicPosterTheme(enabled: Boolean) = updateUserPreferences { it.copy(dynamicPosterTheme = enabled) }
    suspend fun setAnime4kPreset(preset: Anime4kPreset) = updateUserPreferences { it.copy(anime4kPreset = preset) }
    suspend fun setHwDecMode(mode: HwDecMode) = updateUserPreferences { it.copy(hwDecMode = mode) }
    suspend fun setDebandEnabled(enabled: Boolean) = updateUserPreferences { it.copy(debandEnabled = enabled) }
    suspend fun setAudioBoostPercent(percent: Int) = updateUserPreferences {
        it.copy(audioBoostPercent = percent.coerceIn(100, 200))
    }
    suspend fun setNightAudioMode(enabled: Boolean) = updateUserPreferences { it.copy(nightAudioMode = enabled) }
    suspend fun setSubFontScale(scale: Float) = updateUserPreferences {
        it.copy(subFontScale = scale.coerceIn(0.6f, 2.0f))
    }
    suspend fun setSubPosPercent(percent: Int) = updateUserPreferences {
        it.copy(subPosPercent = percent.coerceIn(50, 100))
    }
    suspend fun setSubAssOverride(mode: SubAssOverrideMode) = updateUserPreferences {
        it.copy(subAssOverride = mode)
    }
    suspend fun setSubBackgroundBox(enabled: Boolean) = updateUserPreferences {
        it.copy(subBackgroundBox = enabled)
    }
    suspend fun setBackgroundAudioEnabled(enabled: Boolean) = updateUserPreferences { it.copy(backgroundAudioEnabled = enabled) }
    suspend fun setAutoSkipOpening(enabled: Boolean) = updateUserPreferences { it.copy(autoSkipOpening = enabled) }
    suspend fun setAutoSkipEnding(enabled: Boolean) = updateUserPreferences { it.copy(autoSkipEnding = enabled) }
    suspend fun setAutoNextEpisode(enabled: Boolean) = updateUserPreferences { it.copy(autoNextEpisode = enabled, autoplayNextEpisode = false) }
    suspend fun setAutoNextCountdownSec(seconds: Int) = updateUserPreferences {
        it.copy(autoNextCountdownSec = seconds.coerceIn(3, 15), autoplayNextEpisode = seconds == 0)
    }
    suspend fun setDoubleTapSeekSec(seconds: Int) = updateUserPreferences {
        it.copy(doubleTapSeekSec = seconds.coerceIn(5, 60), seekStepSeconds = seconds.coerceIn(5, 60))
    }
    suspend fun setHoldPlaybackSpeed(speed: Float) = updateUserPreferences {
        it.copy(holdPlaybackSpeed = speed.coerceIn(1.25f, 3.0f))
    }
    suspend fun setMarkWatchedThresholdPercent(percent: Int) = updateUserPreferences {
        it.copy(markWatchedThresholdPercent = percent.coerceIn(50, 99))
    }
    suspend fun setAntiSpoilerMode(enabled: Boolean) = updateUserPreferences { it.copy(antiSpoilerMode = enabled) }
    suspend fun setHideFillers(enabled: Boolean) = updateUserPreferences { it.copy(hideFillers = enabled) }
    suspend fun setIncognitoMode(enabled: Boolean) = updateUserPreferences { it.copy(incognitoMode = enabled) }
    suspend fun setOfflineMode(enabled: Boolean) = updateUserPreferences { it.copy(offlineMode = enabled) }
    suspend fun setAppLockEnabled(enabled: Boolean) = updateUserPreferences { it.copy(appLockEnabled = enabled) }
    suspend fun setHideRecentPreview(enabled: Boolean) = updateUserPreferences { it.copy(hideRecentPreview = enabled) }
    suspend fun setOnboardingCompleted(completed: Boolean) = updateUserPreferences { it.copy(onboardingCompleted = completed) }
    suspend fun setVoiceoverPriority(studios: List<String>) = updateUserPreferences { it.copy(voiceoverPriority = studios) }

    suspend fun togglePinnedAnime(animeId: String) = updateUserPreferences { prefs ->
        val next = if (animeId in prefs.pinnedAnimeIds) {
            prefs.pinnedAnimeIds - animeId
        } else {
            prefs.pinnedAnimeIds + animeId
        }
        prefs.copy(pinnedAnimeIds = next)
    }

    suspend fun setPinnedAnimeIds(ids: Set<String>, pin: Boolean) = updateUserPreferences { prefs ->
        val next = if (pin) prefs.pinnedAnimeIds + ids else prefs.pinnedAnimeIds - ids
        prefs.copy(pinnedAnimeIds = next)
    }

    suspend fun setAutoBackupConfig(intervalDays: Int, wifiOnly: Boolean) = updateUserPreferences { prefs ->
        prefs.copy(
            autoBackupIntervalDays = intervalDays.coerceIn(0, 30),
            autoBackupWifiOnly = wifiOnly,
        )
    }

    suspend fun setTorrServeConfig(url: String, username: String = "", password: String = "") {
        val cleanUrl = url.trim().trimEnd('/')
        val saved = secureTokenStore.putSecrets(
            mapOf(
                Keys.SECURE_TORRSERVE_USER to username.trim().ifBlank { null },
                Keys.SECURE_TORRSERVE_PASS to password.takeIf { it.isNotBlank() },
            ),
        )
        if (!saved) return
        updateUserPreferences { it.copy(torrServeUrl = cleanUrl) }
    }

    fun getTorrServeCredentials(): Pair<String, String> {
        val user = secureTokenStore.getSecret(Keys.SECURE_TORRSERVE_USER).orEmpty()
        val pass = secureTokenStore.getSecret(Keys.SECURE_TORRSERVE_PASS).orEmpty()
        return user to pass
    }

    suspend fun setAnimePlayerOverride(animeId: String, override: AnimePlayerOverride) = updateUserPreferences { prefs ->
        val next = LinkedHashMap(prefs.perAnimeOverrides)
        next.remove(animeId)
        next[animeId] = override
        // Ограничиваем карту 100 последними тайтлами (LRU), чтобы DataStore оставался компактным.
        while (next.size > 100) {
            val firstKey = next.keys.firstOrNull() ?: break
            next.remove(firstKey)
        }
        prefs.copy(perAnimeOverrides = next)
    }

    suspend fun clearAnimePlayerOverride(animeId: String) = updateUserPreferences { prefs ->
        prefs.copy(perAnimeOverrides = prefs.perAnimeOverrides - animeId)
    }

    suspend fun addExtensionRepoUrl(url: String) = updateUserPreferences { prefs ->
        val normalized = url.trim()
        if (normalized.isEmpty() || normalized in prefs.extensionRepoUrls) prefs
        else prefs.copy(extensionRepoUrls = prefs.extensionRepoUrls + normalized)
    }

    suspend fun removeExtensionRepoUrl(url: String) = updateUserPreferences { prefs ->
        prefs.copy(extensionRepoUrls = prefs.extensionRepoUrls.filterNot { it == url })
    }

    suspend fun trustExtensionSignature(pkg: String, sha256: String) = updateUserPreferences { prefs ->
        prefs.copy(trustedExtensionSignatures = prefs.trustedExtensionSignatures + (pkg to sha256))
    }

    suspend fun untrustExtensionSignature(pkg: String) = updateUserPreferences { prefs ->
        prefs.copy(trustedExtensionSignatures = prefs.trustedExtensionSignatures - pkg)
    }

    suspend fun setSmartAutoDownload(
        nextCount: Int,
        wifiOnly: Boolean,
        autoDeleteWatched: Boolean,
    ) = updateUserPreferences { prefs ->
        prefs.copy(
            autoDownloadNextCount = nextCount.coerceIn(0, 5),
            autoDownloadWifiOnly = wifiOnly,
            autoDeleteWatchedDownloads = autoDeleteWatched,
        )
    }

    suspend fun setSmartNotifyConfig(
        enabled: Boolean,
        intervalHours: Int,
    ) = updateUserPreferences { prefs ->
        prefs.copy(
            notificationsEnabled = enabled,
            notifyIntervalHours = intervalHours.coerceIn(1, 12),
        )
    }

    suspend fun setGithubUpdateRepo(repo: String) = updateUserPreferences { prefs ->
        prefs.copy(githubUpdateRepo = repo.trim())
    }

    suspend fun addSearchHistoryQuery(query: String) = updateUserPreferences { prefs ->
        val clean = query.trim()
        if (clean.length < 2) return@updateUserPreferences prefs
        val updated = (listOf(clean) + prefs.searchHistory.filterNot { it.equals(clean, ignoreCase = true) })
            .take(12)
        prefs.copy(searchHistory = updated)
    }

    suspend fun removeSearchHistoryQuery(query: String) = updateUserPreferences { prefs ->
        prefs.copy(searchHistory = prefs.searchHistory.filterNot { it == query })
    }

    suspend fun clearSearchHistory() = updateUserPreferences { prefs ->
        prefs.copy(searchHistory = emptyList())
    }
}
