package com.aninya.app.di

import com.aninya.app.BuildConfig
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
}
