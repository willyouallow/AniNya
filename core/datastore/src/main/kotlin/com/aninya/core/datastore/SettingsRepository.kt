package com.aninya.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DohProvider
import com.aninya.core.model.MirrorConfig
import com.aninya.core.model.NetworkSettings
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.UserPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.aninyaDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "aninya_preferences",
)

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val NETWORK_SETTINGS_JSON = stringPreferencesKey("network_settings_json")
        val USER_PREFERENCES_JSON = stringPreferencesKey("user_preferences_json")
    }

    val networkSettings: Flow<NetworkSettings> = context.aninyaDataStore.data
        .catch { e ->
            if (e is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw e
        }
        .map { prefs ->
            prefs[Keys.NETWORK_SETTINGS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<NetworkSettings>(raw) }.getOrNull()
            } ?: NetworkSettings()
        }

    val userPreferences: Flow<UserPreferences> = context.aninyaDataStore.data
        .catch { e ->
            if (e is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw e
        }
        .map { prefs ->
            prefs[Keys.USER_PREFERENCES_JSON]?.let { raw ->
                runCatching { json.decodeFromString<UserPreferences>(raw) }.getOrNull()
            } ?: UserPreferences()
        }

    suspend fun updateNetworkSettings(transform: (NetworkSettings) -> NetworkSettings) {
        context.aninyaDataStore.edit { prefs ->
            val current = prefs[Keys.NETWORK_SETTINGS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<NetworkSettings>(raw) }.getOrNull()
            } ?: NetworkSettings()
            prefs[Keys.NETWORK_SETTINGS_JSON] = json.encodeToString(transform(current))
        }
    }

    suspend fun setDohProvider(provider: DohProvider, customUrl: String = "") {
        updateNetworkSettings { it.copy(dohProvider = provider, customDohUrl = customUrl) }
    }

    suspend fun setProxyConfig(proxy: ProxyConfig) {
        updateNetworkSettings { it.copy(proxy = proxy) }
    }

    suspend fun setMirrorConfig(mirrors: MirrorConfig) {
        updateNetworkSettings { it.copy(mirrors = mirrors) }
    }

    suspend fun updateUserPreferences(transform: (UserPreferences) -> UserPreferences) {
        context.aninyaDataStore.edit { prefs ->
            val current = prefs[Keys.USER_PREFERENCES_JSON]?.let { raw ->
                runCatching { json.decodeFromString<UserPreferences>(raw) }.getOrNull()
            } ?: UserPreferences()
            prefs[Keys.USER_PREFERENCES_JSON] = json.encodeToString(transform(current))
        }
    }

    suspend fun setOledDarkMode(enabled: Boolean) = updateUserPreferences { it.copy(oledDarkMode = enabled) }
    suspend fun setDynamicPosterTheme(enabled: Boolean) = updateUserPreferences { it.copy(dynamicPosterTheme = enabled) }
    suspend fun setAnime4kPreset(preset: Anime4kPreset) = updateUserPreferences { it.copy(anime4kPreset = preset) }
    suspend fun setAutoSkipOpening(enabled: Boolean) = updateUserPreferences { it.copy(autoSkipOpening = enabled) }
    suspend fun setAutoSkipEnding(enabled: Boolean) = updateUserPreferences { it.copy(autoSkipEnding = enabled) }
    suspend fun setAntiSpoilerMode(enabled: Boolean) = updateUserPreferences { it.copy(antiSpoilerMode = enabled) }
    suspend fun setOnboardingCompleted(completed: Boolean) = updateUserPreferences { it.copy(onboardingCompleted = completed) }
    suspend fun setVoiceoverPriority(studios: List<String>) = updateUserPreferences { it.copy(voiceoverPriority = studios) }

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
