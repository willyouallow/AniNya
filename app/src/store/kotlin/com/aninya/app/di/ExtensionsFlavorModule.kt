package com.aninya.app.di

import com.aninya.app.updater.AppUpdater
import com.aninya.app.updater.NoOpAppUpdater
import com.aninya.provider.api.ExtensionManager
import com.aninya.provider.api.NoOpExtensionManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ExtensionsFlavorModule {

    @Provides
    @Singleton
    fun provideExtensionManager(): ExtensionManager = NoOpExtensionManager()

    @Provides
    @Singleton
    fun provideAppUpdater(): AppUpdater = NoOpAppUpdater()
}
