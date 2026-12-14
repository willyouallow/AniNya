package com.aninya.core.network

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.MirrorConfig
import com.aninya.core.model.MirrorProbeResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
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
            okHttpClient.newCall(request).awaitResponse().use { response ->
                if (!response.isSuccessful) {
                    return@withContext AppResult.Error(AppError.Network("HTTP ${response.code} при загрузке зеркал"))
                }
                val body = response.body.string()
                val parsed = json.decodeFromString<MirrorConfig>(body)
                    .copy(remoteConfigUrl = remoteUrl.trim(), updatedAt = System.currentTimeMillis())
                settingsRepository.setMirrorConfig(parsed)
                AppResult.Success(parsed)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppResult.Error(AppError.Network(e.message ?: "Ошибка обновления зеркал", e))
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

    private suspend fun probeSingle(name: String, url: String): MirrorProbeResult {
        var code: Int? = null
        var err: String? = null
        val isGraphQl = name.contains("GraphQL", ignoreCase = true)
        val elapsed = measureTimeMillis {
            try {
                val request = Request.Builder()
                    .url(url)
                    .head()
                    .header("User-Agent", "AniNya-Android/0.4")
                    .build()
                okHttpClient.newCall(request).awaitResponse().use { resp ->
                    code = resp.code
                    val accepted = resp.code in 200..399 ||
                        resp.code == 405 ||
                        (isGraphQl && resp.code == 400)
                    if (!accepted) {
                        err = when (resp.code) {
                            403 -> "HTTP 403 (WAF/Cloudflare)"
                            451 -> "HTTP 451 (блокировка)"
                            else -> "HTTP ${resp.code}"
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                err = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
            }
        }
        val statusCode = code
        val ok = err == null && statusCode != null && (
            statusCode in 200..399 || statusCode == 405 || (isGraphQl && statusCode == 400)
        )
        return MirrorProbeResult(
            name = name,
            url = url,
            reachable = ok,
            latencyMs = if (ok) elapsed else null,
            statusCode = code,
            error = err,
        )
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            },
        )
    }
}
