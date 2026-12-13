package com.aninya.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.model.WatchStatus
import com.aninya.data.tracker.ShikimoriAccount
import com.aninya.data.tracker.ShikimoriSyncRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import javax.inject.Inject

data class GenreStatUi(
    val genre: String,
    val count: Int,
    val share: Float,
)

data class WatchHistoryItemUi(
    val animeId: String,
    val titleRu: String,
    val posterUrl: String?,
    val episodeNumber: Int,
    val positionMs: Long,
    val durationMs: Long,
    val isWatched: Boolean,
    val providerId: String,
    val voiceover: String?,
    val watchedAt: Long,
)

data class ProfileStatsUiState(
    val account: ShikimoriAccount? = null,
    val pendingSyncCount: Int = 0,
    val isSyncing: Boolean = false,
    val statusMessage: String? = null,
    val totalTitles: Int = 0,
    val totalEpisodesWatched: Int = 0,
    val estimatedMinutesWatched: Long = 0L,
    val averageScore: Float? = null,
    val scoredCount: Int = 0,
    val countsByStatus: Map<WatchStatus, Int> = emptyMap(),
    val topGenres: List<GenreStatUi> = emptyList(),
    val watchHistory: List<WatchHistoryItemUi> = emptyList(),
)

@HiltViewModel
class ProfileStatsViewModel @Inject constructor(
    private val libraryDao: LibraryDao,
    private val animeDao: AnimeDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val json: Json,
) : ViewModel() {

    private val isSyncing = MutableStateFlow(false)
    private val statusMessage = MutableStateFlow<String?>(null)

    private val accountFlow = combine(
        shikimoriSyncRepository.account,
        shikimoriSyncRepository.pendingSyncCount,
        isSyncing,
        statusMessage,
    ) { account, pending, syncing, msg ->
        AccountMeta(account, pending, syncing, msg)
    }

    val uiState: StateFlow<ProfileStatsUiState> = combine(
        libraryDao.observeAll(),
        episodeProgressDao.observeWatchHistory(limit = 40),
        accountFlow,
    ) { entries, historyRows, accMeta ->
        val countsByStatus = WatchStatus.entries.associateWith { st ->
            entries.count { it.status == st }
        }
        val totalEpisodes = entries.sumOf { it.watchedEpisodesCount.coerceAtLeast(0) }
        val scored = entries.filter { it.score > 0 }
        val avgScore = if (scored.isNotEmpty()) {
            scored.map { it.score }.average().toFloat()
        } else null

        val genreFreq = LinkedHashMap<String, Int>()
        for (entry in entries) {
            val cached = animeDao.getById(entry.animeId) ?: continue
            val genres = runCatching { json.decodeFromString<List<String>>(cached.genresJson) }.getOrDefault(emptyList())
            for (g in genres) {
                if (g.isNotBlank()) {
                    genreFreq[g] = (genreFreq[g] ?: 0) + 1
                }
            }
        }
        val sortedGenres = genreFreq.entries
            .sortedByDescending { it.value }
            .take(8)
        val maxGenreCount = (sortedGenres.firstOrNull()?.value ?: 1).coerceAtLeast(1)
        val topGenres = sortedGenres.map { (name, cnt) ->
            GenreStatUi(genre = name, count = cnt, share = cnt.toFloat() / maxGenreCount.toFloat())
        }

        val history = historyRows.map { row ->
            WatchHistoryItemUi(
                animeId = row.anime.id,
                titleRu = row.anime.titleRu,
                posterUrl = row.anime.posterUrl,
                episodeNumber = row.progress.episodeNumber,
                positionMs = row.progress.positionMs,
                durationMs = row.progress.durationMs,
                isWatched = row.progress.isWatched,
                providerId = row.progress.lastProviderId ?: "aniliberty",
                voiceover = row.progress.lastVoiceover,
                watchedAt = row.progress.watchedAt,
            )
        }

        ProfileStatsUiState(
            account = accMeta.account,
            pendingSyncCount = accMeta.pending,
            isSyncing = accMeta.syncing,
            statusMessage = accMeta.message,
            totalTitles = entries.size,
            totalEpisodesWatched = totalEpisodes,
            estimatedMinutesWatched = totalEpisodes * 24L,
            averageScore = avgScore,
            scoredCount = scored.size,
            countsByStatus = countsByStatus,
            topGenres = topGenres,
            watchHistory = history,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProfileStatsUiState(),
    )

    fun syncNow() {
        if (isSyncing.value) return
        viewModelScope.launch {
            isSyncing.value = true
            statusMessage.value = null
            try {
                when (val res = shikimoriSyncRepository.syncTwoWay()) {
                    is AppResult.Success -> {
                        val s = res.data
                        statusMessage.value = "Синхронизировано: ↑${s.pushedCount} ↓${s.pulledCount}"
                    }
                    is AppResult.Error -> statusMessage.value = res.error.message
                }
            } finally {
                isSyncing.value = false
            }
        }
    }

    fun clearWatchHistory() {
        viewModelScope.launch {
            episodeProgressDao.clearHistory()
            statusMessage.value = "История просмотров очищена"
        }
    }

    private data class AccountMeta(
        val account: ShikimoriAccount?,
        val pending: Int,
        val syncing: Boolean,
        val message: String?,
    )
}
