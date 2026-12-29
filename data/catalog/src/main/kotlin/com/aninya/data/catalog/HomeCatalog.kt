package com.aninya.data.catalog

import com.aninya.core.common.AppResult
import com.aninya.core.model.Anime
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow

interface HomeCatalog {
    suspend fun loadOfflineCachedAnimes(limit: Int = 20): List<Anime> = emptyList()
    fun observeContinueWatching(limit: Int = 15): Flow<List<ContinueWatchingItem>>
    suspend fun loadLatestReleases(limit: Int = 20): AppResult<List<Anime>>
    suspend fun loadRandomReleases(limit: Int = 6): AppResult<List<Anime>>
    suspend fun loadWeeklySchedule(): AppResult<Map<Int, List<Anime>>>
    suspend fun loadPersonalRecommendations(limit: Int = 14): PersonalRecommendations
    suspend fun loadCatalog(
        filter: com.aninya.core.model.CatalogFilter,
        page: Int = 1,
        limit: Int = 24,
    ): AppResult<List<Anime>>
}

@Module
@InstallIn(SingletonComponent::class)
abstract class HomeCatalogModule {
    @Binds abstract fun homeCatalog(repository: CatalogRepository): HomeCatalog
}
