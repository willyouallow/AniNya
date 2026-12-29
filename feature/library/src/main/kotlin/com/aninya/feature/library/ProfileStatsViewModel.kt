package com.aninya.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.common.DefaultDispatcher
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.model.WatchStatus
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import com.aninya.data.tracker.ShikimoriAccount
import com.aninya.data.tracker.ShikimoriSyncRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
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

data class ActivityDayCell(
    val epochDay: Long,
    val count: Int,
    val level: Int,
)

data class ActivitySummary(
    val heatmapDays: List<ActivityDayCell> = emptyList(),
    val currentStreakDays: Int = 0,
    val bestStreakDays: Int = 0,
    val activeDaysLast12Weeks: Int = 0,
)

object ActivityStatsCalculator {
    const val HEATMAP_WEEKS = 12
    const val HEATMAP_DAYS = HEATMAP_WEEKS * 7

    fun compute(
        watchedTimestampsMs: List<Long>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): ActivitySummary {
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val todayEpoch = today.toEpochDay()
        val countsByDay = HashMap<Long, Int>()
        for (ts in watchedTimestampsMs) {
            if (ts <= 0L) continue
            val day = java.time.Instant.ofEpochMilli(ts).atZone(zoneId).toLocalDate().toEpochDay()
            countsByDay[day] = (countsByDay[day] ?: 0) + 1
        }

        val startDay = todayEpoch - (HEATMAP_DAYS - 1)
        val cells = (startDay..todayEpoch).map { day ->
            val cnt = countsByDay[day] ?: 0
            val level = when {
                cnt <= 0 -> 0
                cnt == 1 -> 1
                cnt <= 3 -> 2
                cnt <= 6 -> 3
                else -> 4
            }
            ActivityDayCell(epochDay = day, count = cnt, level = level)
        }

        val activeDaysSorted = countsByDay.keys.sorted()
        var bestStreak = 0
        var run = 0
        var prevDay: Long? = null
        for (d in activeDaysSorted) {
            run = if (prevDay != null && d == prevDay + 1L) run + 1 else 1
            if (run > bestStreak) bestStreak = run
            prevDay = d
        }

        var currentStreak = 0
        var cursor = when {
            (countsByDay[todayEpoch] ?: 0) > 0 -> todayEpoch
            (countsByDay[todayEpoch - 1L] ?: 0) > 0 -> todayEpoch - 1L
            else -> Long.MIN_VALUE
        }
        while (cursor != Long.MIN_VALUE && (countsByDay[cursor] ?: 0) > 0) {
            currentStreak++
            cursor--
        }

        return ActivitySummary(
            heatmapDays = cells,
            currentStreakDays = currentStreak,
            bestStreakDays = bestStreak,
            activeDaysLast12Weeks = cells.count { it.count > 0 },
        )
    }
}

data class ProfileStatsUiState(
    val account: ShikimoriAccount? = null,
    val displayName: String = "Локальный профиль",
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
    val averageScore: Float? = null,
    val scoredCount: Int = 0,
    val countsByStatus: Map<WatchStatus, Int> = emptyMap(),
    val topGenres: List<GenreStatUi> = emptyList(),
    val topPosters: List<PassportPosterItem> = emptyList(),
    val archetype: ViewerArchetype = ViewerArchetype("🌸", "Путешественник AniNya", "История просмотров только начинается"),
    val activity: ActivitySummary = ActivitySummary(),
    val watchHistory: List<WatchHistoryItemUi> = emptyList(),
)

@HiltViewModel
class ProfileStatsViewModel @Inject constructor(
    private val libraryDao: LibraryDao,
    private val animeDao: AnimeDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    private val animePassportGenerator: AnimePassportGenerator,
    private val json: Json,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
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
        val name = shiki?.nickname ?: al?.username ?: mal?.username ?: "Локальный профиль"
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

    val uiState: StateFlow<ProfileStatsUiState> = combine(
        libraryDao.observeAll(),
        episodeProgressDao.observeWatchHistory(limit = 500),
        accountFlow,
        episodeProgressDao.observeViewingTotals(),
    ) { entries, historyRows, accMeta, totals ->
        val countsByStatus = WatchStatus.entries.associateWith { st ->
            entries.count { it.status == st }
        }
        val totalEpisodes = totals.episodes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val scored = entries.filter { it.score > 0 }
        val avgScore = if (scored.isNotEmpty()) {
            scored.map { it.score }.average().toFloat()
        } else null

        val animeById = entries.map { it.animeId }.distinct().chunked(500).flatMap { animeDao.getByIds(it) }
            .associateBy { it.id }

        val genreFreq = LinkedHashMap<String, Int>()
        val posterCandidates = mutableListOf<Triple<Int, Long, PassportPosterItem>>()
        for (entry in entries) {
            val cached = animeById[entry.animeId] ?: continue
            val genres = runCatching { json.decodeFromString<List<String>>(cached.genresJson) }.getOrDefault(emptyList())
            for (g in genres) {
                if (g.isNotBlank()) {
                    genreFreq[g] = (genreFreq[g] ?: 0) + 1
                }
            }
            if (!cached.posterUrl.isNullOrBlank()) {
                posterCandidates += Triple(
                    entry.score,
                    entry.updatedAt,
                    PassportPosterItem(
                        title = cached.titleRu,
                        posterUrl = cached.posterUrl,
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

        val archetype = AnimePassportGenerator.computeArchetype(
            totalEpisodes = totalEpisodes,
            averageScore = avgScore,
            topGenre = topGenres.firstOrNull()?.genre,
            countsByStatus = countsByStatus,
        )

        val activity = ActivityStatsCalculator.compute(
            watchedTimestampsMs = historyRows.map { it.progress.watchedAt },
        )

        val history = historyRows.take(40).map { row ->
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
            account = accMeta.identity.shiki,
            displayName = accMeta.identity.displayName,
            avatarUrl = accMeta.identity.avatarUrl,
            connectedTrackersLabel = accMeta.identity.connectedLabel,
            hasAnyConnectedTracker = accMeta.identity.hasAny,
            pendingSyncCount = accMeta.pending,
            isSyncing = accMeta.syncing,
            isGeneratingPassport = accMeta.generating,
            statusMessage = accMeta.message,
            totalTitles = entries.size,
            totalEpisodesWatched = totalEpisodes,
            estimatedMinutesWatched = totals.minutes,
            averageScore = avgScore,
            scoredCount = scored.size,
            countsByStatus = countsByStatus,
            topGenres = topGenres,
            topPosters = topPosters,
            archetype = archetype,
            activity = activity,
            watchHistory = history,
        )
    }
        .flowOn(defaultDispatcher)
        .stateIn(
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
                    "Нет подключённых трекеров"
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
                    nickname = snapshot.displayName.takeIf { snapshot.hasAnyConnectedTracker } ?: "AniNya Отаку",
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
                statusMessage.value = "Не удалось создать карточку: ${e.message}"
            } finally {
                isGeneratingPassport.value = false
            }
        }
    }

    fun clearWatchHistory() {
        viewModelScope.launch {
            episodeProgressDao.clearHistory()
            statusMessage.value = "История просмотров очищена"
        }
    }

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
