package com.aninya.core.network

import android.content.Context
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.aninya.core.common.ApplicationScope
import com.aninya.core.datastore.SettingsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import java.net.PasswordAuthentication
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        encodeDefaults = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(
        dynamicDns: DynamicDns,
        dynamicProxySelector: DynamicProxySelector,
        settingsRepository: SettingsRepository,
        @ApplicationScope applicationScope: CoroutineScope,
    ): OkHttpClient {
        // Реактивно применяем изменения DoH и прокси без пересоздания OkHttpClient.
        settingsRepository.networkSettings
            .onEach { settings ->
                dynamicDns.update(settings)
                dynamicProxySelector.update(settings.proxy)
                if (settings.proxy.isActive && settings.proxy.username.isNotBlank()) {
                    java.net.Authenticator.setDefault(
                        object : java.net.Authenticator() {
                            override fun getPasswordAuthentication(): PasswordAuthentication? {
                                val cfg = dynamicProxySelector.current()
                                return if (cfg.isActive && cfg.username.isNotBlank()) {
                                    PasswordAuthentication(cfg.username, cfg.password.toCharArray())
                                } else {
                                    null
                                }
                            }
                        },
                    )
                }
            }
            .launchIn(applicationScope)

        val proxyAuthenticator = Authenticator { _, response ->
            val cfg = dynamicProxySelector.current()
            if (!cfg.isActive || cfg.username.isBlank()) return@Authenticator null
            if (response.request.header("Proxy-Authorization") != null) return@Authenticator null
            val credential = Credentials.basic(cfg.username, cfg.password)
            response.request.newBuilder()
                .header("Proxy-Authorization", credential)
                .build()
        }

        return OkHttpClient.Builder()
            .dns(dynamicDns)
            .proxySelector(dynamicProxySelector)
            .proxyAuthenticator(proxyAuthenticator)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Единый Coil 3 ImageLoader поверх нашего OkHttpClient — постеры с Shikimori
     * автоматически проходят через настроенный DoH и Split-Routing прокси.
     */
    @Provides
    @Singleton
    fun provideImageLoader(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
    ): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { okHttpClient }))
        }
        .crossfade(true)
        .build()
}
