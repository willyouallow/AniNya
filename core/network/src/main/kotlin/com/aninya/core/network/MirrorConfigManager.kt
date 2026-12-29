package com.aninya.core.network

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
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
        val cleanUrl = remoteUrl.trim()
        val parsedRemote = cleanUrl.toHttpUrlOrNull()
        if (parsedRemote == null || !parsedRemote.isHttps) {
            return@withContext AppResult.Error(AppError.Network("URL удалённого конфига зеркал должен использовать HTTPS"))
        }
        try {
            val request = Request.Builder()
                .url(parsedRemote)
                .header("Accept", "application/json")
                .build()
            okHttpClient.newCall(request).awaitResponse().use { response ->
                if (!response.isSuccessful) {
                    return@withContext AppResult.Error(AppError.Network(appText(TextRes.string.aninya_http_while_loading_mirrors, response.code)))
                }
                val body = response.body.string()
                val raw = json.decodeFromString<MirrorConfig>(body)
                val validated = sanitizeMirrors(raw, cleanUrl)
                settingsRepository.setMirrorConfig(validated)
                AppResult.Success(validated)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppResult.Error(AppError.Network(e.message ?: appText(TextRes.string.aninya_could_not_update_mirrors), e))
        }
    }

    /**
     * Защищает OAuth-токены от утечки через подменённый удалённый манифест:
     * принимает только HTTPS-URL и разрешённые домены Shikimori / AniList / AniLiberty.
     */
    private fun sanitizeMirrors(candidate: MirrorConfig, remoteUrl: String): MirrorConfig {
        val defaults = MirrorConfig()
        fun isAllowedHttps(url: String, allowedSuffixes: List<String>): Boolean {
            val parsed = url.trim().toHttpUrlOrNull() ?: return false
            if (!parsed.isHttps) return false
            val host = parsed.host.lowercase()
            return allowedSuffixes.any { suffix -> host == suffix || host.endsWith(".$suffix") }
        }
        val safeShiki = candidate.shikimoriMirrors
            .map { it.trim().trimEnd('/') }
            .filter { isAllowedHttps(it, ALLOWED_SHIKIMORI_DOMAINS) }
            .distinct()
            .ifEmpty { defaults.shikimoriMirrors }
        val safeLibria = candidate.anilibertyBaseUrl.trim().takeIf {
            isAllowedHttps(it, ALLOWED_ANILIBERTY_DOMAINS)
        } ?: defaults.anilibertyBaseUrl
        val safeAniList = candidate.anilistGraphQlUrl.trim().takeIf {
            isAllowedHttps(it, ALLOWED_ANILIST_DOMAINS)
        } ?: defaults.anilistGraphQlUrl
        return candidate.copy(
            anilibertyBaseUrl = safeLibria,
            shikimoriMirrors = safeShiki,
            anilistGraphQlUrl = safeAniList,
            remoteConfigUrl = remoteUrl,
            updatedAt = System.currentTimeMillis(),
        )
    }

    /**
     * Параллельно проверяет доступность ключевых хостов через настроенный OkHttpClient (DoH + прокси).
     */
    suspend fun probeAllMirrors(): List<MirrorProbeResult> = withContext(ioDispatcher) {
        val mirrors = getCurrentMirrors()
        val targets = buildList {
            val libriaHost = mirrors.anilibertyBaseUrl.toHttpUrlOrNull()?.host ?: "aniliberty"
            add("AniLiberty ($libriaHost)" to "${mirrors.anilibertyBaseUrl.trimEnd('/')}/anime/releases/latest?limit=1")
            mirrors.shikimoriMirrors.forEach { base ->
                val host = base.toHttpUrlOrNull()?.host ?: base
                add("Shikimori ($host)" to "${base.trimEnd('/')}/api/animes?limit=1")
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
                    .header("User-Agent", "AniNya-Android/0.5")
                    .build()
                okHttpClient.newCall(request).awaitResponse().use { resp ->
                    code = resp.code
                    val accepted = resp.code in 200..399 ||
                        resp.code == 405 ||
                        (isGraphQl && resp.code == 400)
                    if (!accepted) {
                        err = when (resp.code) {
                            403 -> "HTTP 403 (WAF/Cloudflare)"
                            451 -> appText(TextRes.string.aninya_http_451_unavailable)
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

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response) { _, _, _ -> response.close() }
                    } else {
                        response.close()
                    }
                }
            },
        )
    }

    companion object {
        private val ALLOWED_SHIKIMORI_DOMAINS = listOf("shikimori.io", "shikimori.one", "shikimori.rip", "shikimori.me", "shiki.one")
        private val ALLOWED_ANILIBERTY_DOMAINS = listOf("aniliberty.top", "anilibria.top", "anilibria.tv", "anilibria.wtf")
        private val ALLOWED_ANILIST_DOMAINS = listOf("anilist.co")
    }
}
