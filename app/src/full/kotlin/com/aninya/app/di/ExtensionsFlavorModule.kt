package com.aninya.app.di

import com.aninya.app.updater.AppUpdater
import com.aninya.app.updater.GitHubAppUpdater
import com.aninya.provider.aniyomi.AniyomiExtensionManager
import com.aninya.provider.api.ExtensionManager
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ExtensionsFlavorModule {

    @Binds
    @Singleton
    abstract fun bindExtensionManager(impl: AniyomiExtensionManager): ExtensionManager

    @Binds
    @Singleton
    abstract fun bindAppUpdater(impl: GitHubAppUpdater): AppUpdater
}
