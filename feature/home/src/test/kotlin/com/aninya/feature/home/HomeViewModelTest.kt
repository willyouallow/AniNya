package com.aninya.feature.home

import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.model.Anime
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.EpisodeProgress
import com.aninya.data.catalog.ContinueWatchingItem
import com.aninya.data.catalog.HomeCatalog
import com.aninya.data.catalog.PersonalRecommendations
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeViewModelTest {
    private class Fake : HomeCatalog {
        val history = MutableStateFlow(emptyList<ContinueWatchingItem>())
        val release = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        var latest: suspend () -> AppResult<List<Anime>> = { AppResult.Error(AppError.Network("offline")) }

        private suspend fun <T> request(block: suspend () -> T): T {
            peak = maxOf(peak, ++active)
            return try { block() } finally { active-- }
        }

        override fun observeContinueWatching(limit: Int) = history
        override suspend fun loadCatalog(filter: CatalogFilter, page: Int, limit: Int) =
            request { release.await(); AppResult.Error(AppError.Network("offline")) }
        override suspend fun loadLatestReleases(limit: Int) = request { latest() }
        override suspend fun loadRandomReleases(limit: Int) = AppResult.Success(emptyList<Anime>())
        override suspend fun loadWeeklySchedule() =
            request { release.await(); AppResult.Success(emptyMap<Int, List<Anime>>()) }
        override suspend fun loadPersonalRecommendations(limit: Int) =
            request { release.await(); PersonalRecommendations(null, emptyList()) }
    }

    private val title = Anime("shiki:1", titleRu = "Example")

    @Test
    fun localHistoryRemainsVisibleWhileOffline() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val data = Fake()
        val vm = HomeViewModel(data)
        val observer = backgroundScope.launch { vm.uiState.collect {} }
        try {
            val item = ContinueWatchingItem(title, EpisodeProgress(title.id, 3, 10, 100, false))
            data.history.value = listOf(item)
            runCurrent()
            assertFalse(vm.uiState.value.isLoading)
            assertEquals(listOf(item), vm.uiState.value.continueWatching)
            data.release.complete(Unit)
            runCurrent()
            assertNull(vm.uiState.value.error)
            assertEquals(listOf(item), vm.uiState.value.continueWatching)
            assertEquals(3, data.peak)
        } finally {
            observer.cancelAndJoin()
            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun slowCancelledRequestCannotReplaceNewerResults() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val data = Fake()
        val old = CompletableDeferred<Unit>()
        data.latest = {
            withContext(NonCancellable) { old.await() }
            AppResult.Success(listOf(title.copy(id = "stale")))
        }
        val vm = HomeViewModel(data)
        val observer = backgroundScope.launch { vm.uiState.collect {} }
        try {
            runCurrent()
            data.latest = { AppResult.Success(listOf(title)) }
            vm.refresh()
            runCurrent()
            assertTrue(vm.uiState.value.isRefreshing)
            assertEquals(listOf(title), vm.uiState.value.latestReleases)
            old.complete(Unit)
            data.release.complete(Unit)
            runCurrent()
            assertEquals(listOf(title), vm.uiState.value.latestReleases)
            assertFalse(vm.uiState.value.isRefreshing)
            assertTrue(data.peak <= 3)
        } finally {
            old.complete(Unit)
            observer.cancelAndJoin()
            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            Dispatchers.resetMain()
        }
    }
}
