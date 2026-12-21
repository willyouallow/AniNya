package com.aninya.core.network

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.request.crossfade
import com.aninya.core.common.ApplicationScope
import com.aninya.core.datastore.SettingsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.io.File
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
        fun applyNetworkSettings(settings: com.aninya.core.model.NetworkSettings, client: OkHttpClient?) {
            dynamicProxySelector.update(settings.proxy)
            dynamicDns.update(settings)
            if (settings.proxy.isActive && settings.proxy.username.isNotBlank()) {
                java.net.Authenticator.setDefault(
                    object : java.net.Authenticator() {
                        override fun getPasswordAuthentication(): PasswordAuthentication? {
                            val isProxyOrSocks = requestorType == RequestorType.PROXY ||
                                requestingProtocol.equals("SOCKS5", ignoreCase = true) ||
                                requestingProtocol.equals("SOCKS", ignoreCase = true) ||
                                requestingPrompt.orEmpty().contains("SOCKS", ignoreCase = true)
                            if (!isProxyOrSocks) return null
                            val cfg = dynamicProxySelector.current()
                            if (!cfg.isActive || cfg.username.isBlank()) return null
                            val reqHost = requestingHost?.trim().orEmpty()
                            val reqPort = requestingPort
                            val hostMatches = reqHost.equals(cfg.host.trim(), ignoreCase = true) ||
                                (requestingSite?.hostAddress?.equals(cfg.host.trim(), ignoreCase = true) == true)
                            val portMatches = reqPort <= 0 || reqPort == cfg.port
                            return if (hostMatches && portMatches) {
                                PasswordAuthentication(cfg.username, cfg.password.toCharArray())
                            } else {
                                null
                            }
                        }
                    },
                )
            } else {
                java.net.Authenticator.setDefault(null)
            }
            client?.connectionPool?.evictAll()
        }

        // Синхронно прогреваем стартовую конфигурацию DoH/прокси до первых сетевых запросов.
        val initialSettings = runCatching {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(300L) { settingsRepository.networkSettings.first() }
            }
        }.getOrNull()
        if (initialSettings != null) {
            applyNetworkSettings(initialSettings, client = null)
        }

        val proxyAuthenticator = Authenticator { _, response ->
            val cfg = dynamicProxySelector.current()
            if (!cfg.isActive || cfg.username.isBlank()) return@Authenticator null
            if (response.request.header("Proxy-Authorization") != null) return@Authenticator null
            val credential = Credentials.basic(cfg.username, cfg.password, Charsets.UTF_8)
            response.request.newBuilder()
                .header("Proxy-Authorization", credential)
                .build()
        }

        val okHttpClient = OkHttpClient.Builder()
            .dns(dynamicDns)
            .proxySelector(dynamicProxySelector)
            .proxyAuthenticator(proxyAuthenticator)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        // Реактивно применяем изменения DoH и прокси без пересоздания OkHttpClient, сбрасывая старый пул соединений.
        settingsRepository.networkSettings
            .onEach { settings -> applyNetworkSettings(settings, okHttpClient) }
            .launchIn(applicationScope)

        return okHttpClient
    }

    /**
     * Единый оптимизированный Coil 3 ImageLoader поверх нашего OkHttpClient:
     * - постеры проходят через DoH и Split-Routing прокси;
     * - 25% RAM MemoryCache + 128 MiB DiskCache + RGB_565;
     * - отключённый crossfade убирает лишний alpha-слой при быстром скролле.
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
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context, percent = 0.25)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(File(context.cacheDir, "coil_image_cache").toOkioPath())
                .maxSizeBytes(128L * 1024L * 1024L)
                .build()
        }
        .allowRgb565(true)
        .crossfade(false)
        .build()
}
