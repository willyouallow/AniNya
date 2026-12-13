package com.aninya.data.skip

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class SkipModule {

    @Binds
    @Singleton
    abstract fun bindAniSkipRemoteSource(impl: AniSkipClient): AniSkipRemoteSource
}
