package com.aninya.core.network

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.MirrorConfig
import com.aninya.core.model.MirrorProbeResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.system.measureTimeMillis

/**
 * Управляет списком зеркал (AniLiberty, Shikimori, AniList), подтягивает удалённый JSON-манифест
 * и позволяет в реальном времени проверять доступность доменов с текущими DoH/прокси.
 */
@Singleton
class MirrorConfigManager @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val settingsRepository: SettingsRepository,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun getCurrentMirrors(): MirrorConfig =
        settingsRepository.networkSettings.first().mirrors

    suspend fun refreshFromRemote(remoteUrl: String): AppResult<MirrorConfig> = withContext(ioDispatcher) {
        if (remoteUrl.isBlank()) {
            return@withContext AppResult.Error(AppError.Network("URL удалённого конфига зеркал не задан"))
        }
        try {
            val request = Request.Builder()
                .url(remoteUrl.trim())
                .header("Accept", "application/json")
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext AppResult.Error(AppError.Network("HTTP ${response.code} при загрузке зеркал"))
                }
                val body = response.body.string()
                val parsed = json.decodeFromString<MirrorConfig>(body)
                    .copy(remoteConfigUrl = remoteUrl.trim(), updatedAt = System.currentTimeMillis())
                settingsRepository.setMirrorConfig(parsed)
                AppResult.Success(parsed)
            }
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network(t.message ?: "Ошибка обновления зеркал", t))
        }
    }

    /**
     * Параллельно проверяет доступность ключевых хостов через настроенный OkHttpClient (DoH + прокси).
     */
    suspend fun probeAllMirrors(): List<MirrorProbeResult> = withContext(ioDispatcher) {
        val mirrors = getCurrentMirrors()
        val targets = buildList {
            add("AniLiberty API" to "${mirrors.anilibertyBaseUrl.trimEnd('/')}/anime/releases/latest?limit=1")
            mirrors.shikimoriMirrors.forEachIndexed { idx, base ->
                val label = if (idx == 0) "Shikimori (основной)" else "Shikimori (зеркало)"
                add(label to "${base.trimEnd('/')}/api/animes?limit=1")
            }
            add("AniList GraphQL" to mirrors.anilistGraphQlUrl)
        }

        coroutineScope {
            targets.map { (name, url) ->
                async { probeSingle(name, url) }
            }.awaitAll()
        }
    }

    private fun probeSingle(name: String, url: String): MirrorProbeResult {
        var code: Int? = null
        var err: String? = null
        val elapsed = measureTimeMillis {
            try {
                val request = Request.Builder()
                    .url(url)
                    .head()
                    .header("User-Agent", "AniNya-Android/0.1")
                    .build()
                okHttpClient.newCall(request).execute().use { resp ->
                    code = resp.code
                    // GraphQL endpoints often return 405 Method Not Allowed on HEAD, which still proves reachability.
                    if (resp.code >= 500 || resp.code == 451) {
                        err = "HTTP ${resp.code}"
                    }
                }
            } catch (t: Throwable) {
                err = t.javaClass.simpleName + (t.message?.let { ": $it" } ?: "")
            }
        }
        val statusCode = code
        val ok = err == null && statusCode != null && statusCode < 500 && statusCode != 451
        return MirrorProbeResult(
            name = name,
            url = url,
            reachable = ok,
            latencyMs = if (ok) elapsed else null,
            statusCode = code,
            error = err,
        )
    }
}
