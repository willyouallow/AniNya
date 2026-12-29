package com.aninya.feature.downloads

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.UserPreferences
import com.aninya.data.download.DownloadEntryUi
import com.aninya.data.download.DownloadRepository
import com.aninya.data.download.SmartNotifyScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DownloadsUiState(
    val downloads: List<DownloadEntryUi> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
    val statusMessage: String? = null,
)

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloadRepository: DownloadRepository,
    private val settingsRepository: SettingsRepository,
    private val smartNotifyScheduler: SmartNotifyScheduler,
) : ViewModel() {

    private val statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<DownloadsUiState> = combine(
        downloadRepository.observeAllDownloads(),
        settingsRepository.userPreferences,
        statusMessage,
    ) { downloads, prefs, msg ->
        DownloadsUiState(
            downloads = downloads,
            preferences = prefs,
            statusMessage = msg,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DownloadsUiState(),
    )

    fun pause(item: DownloadEntryUi) {
        viewModelScope.launch {
            downloadRepository.pauseDownload(item)
        }
    }

    fun resume(item: DownloadEntryUi) {
        viewModelScope.launch {
            statusMessage.value = null
            val res = downloadRepository.resumeDownload(
                animeId = item.animeId,
                episodeNumber = item.episodeNumber,
                providerId = item.providerId,
                voiceover = item.voiceover,
                quality = item.quality,
            )
            if (res is AppResult.Error) {
                statusMessage.value = res.error.message
            }
        }
    }

    fun delete(item: DownloadEntryUi) {
        viewModelScope.launch {
            downloadRepository.deleteDownload(item)
        }
    }

    fun updateSmartAutoDownload(
        nextCount: Int,
        wifiOnly: Boolean,
        autoDeleteWatched: Boolean,
    ) {
        viewModelScope.launch {
            settingsRepository.setSmartAutoDownload(nextCount, wifiOnly, autoDeleteWatched)
        }
    }

    fun updateSmartNotify(enabled: Boolean, intervalHours: Int) {
        viewModelScope.launch {
            settingsRepository.setSmartNotifyConfig(enabled, intervalHours)
            smartNotifyScheduler.syncSchedule(enabled, intervalHours)
        }
    }

    fun checkNewEpisodesNow() {
        smartNotifyScheduler.checkNowOnce()
        statusMessage.value = appText(TextRes.string.aninya_checking_for_new_episodes_from_your_preferred)
    }
}
