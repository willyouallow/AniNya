package com.aninya.provider.aniyomi

import android.app.Application
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.OkHttpClient
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Инициализирует глобальный реестр `uy.kohesive.injekt.Injekt`, через который
 * загруженные APK-расширения Aniyomi получают Application, наш единый OkHttpClient
 * (с DoH + Split-Routing прокси), Json и ProtoBuf.
 */
@Singleton
class AniyomiBridgeInitializer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) {
    @Volatile
    private var initialized = false

    @OptIn(ExperimentalSerializationApi::class)
    fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext as? Application
            if (app != null) {
                Injekt.addSingleton<Application>(app)
            }
            Injekt.addSingleton<Context>(context.applicationContext)
            Injekt.addSingleton<NetworkHelper>(NetworkHelper(context.applicationContext, okHttpClient))
            Injekt.addSingleton<Json>(json)
            Injekt.addSingleton<ProtoBuf>(ProtoBuf)
            initialized = true
        }
    }
}
