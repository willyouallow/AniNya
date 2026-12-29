package com.aninya.feature.library

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.model.WatchStatus
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import com.aninya.data.tracker.ShikimoriAccount
import com.aninya.data.tracker.ShikimoriSyncRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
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
    val displayName: String = appText(TextRes.string.aninya_local_profile),
    val avatarUrl: String? = null,
    val connectedTrackersLabel: String? = null,
    val hasAnyConnectedTracker: Boolean = false,
    val pendingSyncCount: Int = 0,
    val isSyncing: Boolean = false,
    val isGeneratingPassport: Boolean = false,
    val statusMessage: String? = null,
    val totalTitles: Int = 0,
    val totalEpisodesWatched: Int = 0,
    val estimatedMinutesWatched: Long = 0L,
    val repeats: Int = 0,
    val averageScore: Float? = null,
    val scoredCount: Int = 0,
    val countsByStatus: Map<WatchStatus, Int> = emptyMap(),
    val topGenres: List<GenreStatUi> = emptyList(),
    val topPosters: List<PassportPosterItem> = emptyList(),
    val archetype: ViewerArchetype = ViewerArchetype("🌸", appText(TextRes.string.aninya_aninya_explorer), appText(TextRes.string.aninya_your_watch_history_is_just_beginning)),
    val watchHistory: List<WatchHistoryItemUi> = emptyList(),
)

@HiltViewModel
class ProfileStatsViewModel @Inject constructor(
    private val libraryDao: LibraryDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    private val animePassportGenerator: AnimePassportGenerator,
    private val json: Json,
) : ViewModel() {

    private val isSyncing = MutableStateFlow(false)
    private val isGeneratingPassport = MutableStateFlow(false)
    private val statusMessage = MutableStateFlow<String?>(null)

    private val trackersFlow = combine(
        shikimoriSyncRepository.account,
        multiTrackerSyncCoordinator.aniListAccount,
        multiTrackerSyncCoordinator.malAccount,
    ) { shiki, al, mal ->
        val labels = buildList {
            if (shiki != null) add("Shikimori")
            if (al != null) add("AniList")
            if (mal != null) add("MAL")
        }
        val name = shiki?.nickname ?: al?.username ?: mal?.username ?: appText(TextRes.string.aninya_local_profile)
        val avatar = shiki?.avatarUrl ?: al?.avatarUrl ?: mal?.avatarUrl
        TrackerIdentity(
            shiki = shiki,
            displayName = name,
            avatarUrl = avatar,
            connectedLabel = labels.takeIf { it.isNotEmpty() }?.joinToString(" · "),
            hasAny = labels.isNotEmpty(),
        )
    }

    private val accountFlow = combine(
        trackersFlow,
        shikimoriSyncRepository.pendingSyncCount,
        isSyncing,
        isGeneratingPassport,
        statusMessage,
    ) { identity, pending, syncing, generating, msg ->
        AccountMeta(identity, pending, syncing, generating, msg)
    }

    private val librarySummary = libraryDao.observeLibraryStats().distinctUntilChanged().map { entries ->
        val countsByStatus = WatchStatus.entries.associateWith { st ->
            entries.count { it.status == st }
        }
        val scored = entries.filter { it.score > 0 }
        val avgScore = if (scored.isNotEmpty()) {
            scored.map { it.score }.average().toFloat()
        } else null

        val genreFreq = LinkedHashMap<String, Int>()
        val posterCandidates = mutableListOf<Triple<Int, Long, PassportPosterItem>>()
        for (entry in entries) {
            val rawGenres = entry.genresJson ?: continue
            val genres = runCatching { json.decodeFromString<List<String>>(rawGenres) }.getOrDefault(emptyList())
            for (g in genres.distinct()) {
                if (g.isNotBlank()) {
                    genreFreq[g] = (genreFreq[g] ?: 0) + 1
                }
            }
            val poster = entry.posterUrl
            if (!poster.isNullOrBlank()) {
                posterCandidates += Triple(
                    entry.score,
                    entry.updatedAt,
                    PassportPosterItem(
                        title = entry.titleRu ?: continue,
                        posterUrl = poster,
                        score = entry.score,
                    ),
                )
            }
        }
        val sortedGenres = genreFreq.entries
            .sortedByDescending { it.value }
            .take(8)
        val maxGenreCount = (sortedGenres.firstOrNull()?.value ?: 1).coerceAtLeast(1)
        val topGenres = sortedGenres.map { (name, cnt) ->
            GenreStatUi(genre = name, count = cnt, share = cnt.toFloat() / maxGenreCount.toFloat())
        }
        val topPosters = posterCandidates
            .sortedWith(compareByDescending<Triple<Int, Long, PassportPosterItem>> { it.first }.thenByDescending { it.second })
            .take(3)
            .map { it.third }

        LibrarySummary(entries.size, avgScore, scored.size, countsByStatus, topGenres, topPosters)
    }.flowOn(Dispatchers.Default)

    private val recentHistory = episodeProgressDao.observeWatchHistory(limit = 40).map { historyRows ->
        historyRows.map { row ->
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
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    val uiState: StateFlow<ProfileStatsUiState> = combine(
        librarySummary,
        recentHistory,
        accountFlow,
        episodeProgressDao.observeViewingTotals().distinctUntilChanged(),
    ) { summary, history, accMeta, totals ->
        val totalEpisodes = totals.episodes.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val archetype = AnimePassportGenerator.computeArchetype(
            totalEpisodes = totalEpisodes,
            averageScore = summary.averageScore,
            topGenre = summary.topGenres.firstOrNull()?.genre,
            countsByStatus = summary.countsByStatus,
        )
        ProfileStatsUiState(
            account = accMeta.identity.shiki,
            displayName = accMeta.identity.displayName,
            avatarUrl = accMeta.identity.avatarUrl,
            connectedTrackersLabel = accMeta.identity.connectedLabel,
            hasAnyConnectedTracker = accMeta.identity.hasAny,
            pendingSyncCount = accMeta.pending,
            isSyncing = accMeta.syncing,
            isGeneratingPassport = accMeta.generating,
            statusMessage = accMeta.message,
            totalTitles = summary.titles,
            totalEpisodesWatched = totalEpisodes,
            estimatedMinutesWatched = totals.minutes,
            repeats = totals.repeats.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            averageScore = summary.averageScore,
            scoredCount = summary.scored,
            countsByStatus = summary.countsByStatus,
            topGenres = summary.topGenres,
            topPosters = summary.topPosters,
            archetype = archetype,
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
                val results = multiTrackerSyncCoordinator.syncAllConnected()
                statusMessage.value = if (results.isEmpty()) {
                    appText(TextRes.string.aninya_no_trackers_connected)
                } else {
                    results.joinToString(" · ")
                }
            } finally {
                isSyncing.value = false
            }
        }
    }

    fun generatePassportCard(onReady: (android.net.Uri) -> Unit) {
        if (isGeneratingPassport.value) return
        val snapshot = uiState.value
        viewModelScope.launch {
            isGeneratingPassport.value = true
            statusMessage.value = null
            try {
                val uri = animePassportGenerator.generateShareablePng(
                    nickname = snapshot.displayName.takeIf { snapshot.hasAnyConnectedTracker } ?: appText(TextRes.string.aninya_aninya_fan),
                    avatarUrl = snapshot.avatarUrl,
                    totalTitles = snapshot.totalTitles,
                    totalEpisodes = snapshot.totalEpisodesWatched,
                    estimatedMinutes = snapshot.estimatedMinutesWatched,
                    averageScore = snapshot.averageScore,
                    topGenres = snapshot.topGenres,
                    topPosters = snapshot.topPosters,
                    archetype = snapshot.archetype,
                )
                onReady(uri)
            } catch (e: Exception) {
                statusMessage.value = appText(TextRes.string.aninya_could_not_create_card, e.message)
            } finally {
                isGeneratingPassport.value = false
            }
        }
    }

    fun clearWatchHistory() {
        viewModelScope.launch {
            episodeProgressDao.clearHistory()
            statusMessage.value = appText(TextRes.string.aninya_watch_history_cleared)
        }
    }

    private data class LibrarySummary(
        val titles: Int,
        val averageScore: Float?,
        val scored: Int,
        val countsByStatus: Map<WatchStatus, Int>,
        val topGenres: List<GenreStatUi>,
        val topPosters: List<PassportPosterItem>,
    )

    private data class TrackerIdentity(
        val shiki: ShikimoriAccount?,
        val displayName: String,
        val avatarUrl: String?,
        val connectedLabel: String?,
        val hasAny: Boolean,
    )

    private data class AccountMeta(
        val identity: TrackerIdentity,
        val pending: Int,
        val syncing: Boolean,
        val generating: Boolean,
        val message: String?,
    )
}
