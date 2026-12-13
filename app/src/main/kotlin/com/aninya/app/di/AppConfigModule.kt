package com.aninya.app.di

import com.aninya.app.BuildConfig
import com.aninya.data.tracker.AniListOAuthConfig
import com.aninya.data.tracker.MalOAuthConfig
import com.aninya.data.tracker.ShikimoriOAuthConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppConfigModule {

    @Provides
    @Singleton
    fun provideShikimoriOAuthConfig(): ShikimoriOAuthConfig = ShikimoriOAuthConfig(
        defaultClientId = BuildConfig.SHIKIMORI_CLIENT_ID,
        defaultClientSecret = BuildConfig.SHIKIMORI_CLIENT_SECRET,
    )

    @Provides
    @Singleton
    fun provideAniListOAuthConfig(): AniListOAuthConfig = AniListOAuthConfig(
        defaultClientId = BuildConfig.ANILIST_CLIENT_ID,
    )

    @Provides
    @Singleton
    fun provideMalOAuthConfig(): MalOAuthConfig = MalOAuthConfig(
        defaultClientId = BuildConfig.MAL_CLIENT_ID,
    )
}
