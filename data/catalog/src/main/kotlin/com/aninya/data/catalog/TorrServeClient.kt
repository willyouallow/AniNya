package com.aninya.data.catalog

import com.aninya.core.common.AppDiagnosticsLog
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.datastore.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Proxy
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class TorrServeFile(
    val id: Int,
    val path: String,
    val lengthBytes: Long,
) {
    val fileName: String get() = path.substringAfterLast('/').substringAfterLast('\\')
    val isVideo: Boolean
        get() {
            val lower = fileName.lowercase()
            return VIDEO_EXTENSIONS.any { lower.endsWith(it) }
        }

    companion object {
        private val VIDEO_EXTENSIONS = listOf(".mkv", ".mp4", ".webm", ".avi", ".mov", ".ts", ".m4v", ".m2ts")
    }
}

data class TorrServeTorrent(
    val hash: String,
    val title: String,
    val posterUrl: String?,
    val sizeBytes: Long,
    val files: List<TorrServeFile>,
) {
    val videoFiles: List<TorrServeFile> get() = files.filter { it.isVideo }.sortedBy { it.path.lowercase() }
}

/**
 * Клиент TorrServe (MatriX API) для прямого стриминга BDRip / HEVC / FLAC / .ass раздач в libmpv.
 * Автоматически обходит прокси/DoH для локального LAN-подключения к TorrServe.
 */
@Singleton
class TorrServeClient @Inject constructor(
    baseOkHttpClient: OkHttpClient,
    private val settingsRepository: SettingsRepository,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val directClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .proxy(Proxy.NO_PROXY)
        .dns(Dns.SYSTEM)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun ping(serverUrlOverride: String? = null, username: String? = null, password: String? = null): AppResult<String> =
        withContext(ioDispatcher) {
            val base = resolveBaseUrl(serverUrlOverride)
                ?: return@withContext AppResult.Error(AppError.Unknown("Укажите адрес TorrServe, например http://127.0.0.1:8090"))
            val auth = resolveAuthHeader(username, password)
            try {
                val req = Request.Builder()
                    .url("$base/echo")
                    .apply { if (auth != null) header("Authorization", auth) }
                    .get()
                    .build()
                directClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Error(AppError.Network("TorrServe вернул HTTP ${resp.code}"))
                    }
                    val version = resp.body.string().trim().ifBlank { "OK" }
                    AppResult.Success(version)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                AppDiagnosticsLog.warn("TorrServe", "Ping failed for $base", e)
                AppResult.Error(AppError.Network("Нет связи с TorrServe ($base): ${e.message}", e))
            }
        }

    suspend fun listTorrents(serverUrlOverride: String? = null): AppResult<List<TorrServeTorrent>> =
        withContext(ioDispatcher) {
            val base = resolveBaseUrl(serverUrlOverride)
                ?: return@withContext AppResult.Error(AppError.Unknown("TorrServe не настроен"))
            val auth = resolveAuthHeader(null, null)
            val payload = buildJsonObject { put("action", JsonPrimitive("list")) }.toString()
            try {
                val req = Request.Builder()
                    .url("$base/torrents")
                    .apply { if (auth != null) header("Authorization", auth) }
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                directClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Error(AppError.Network("TorrServe HTTP ${resp.code}"))
                    }
                    val body = resp.body.string()
                    val parsed = parseTorrentsArray(body, json)
                    AppResult.Success(parsed)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                AppDiagnosticsLog.warn("TorrServe", "List torrents failed", e)
                AppResult.Error(AppError.Network("Ошибка списка TorrServe: ${e.message}", e))
            }
        }

    suspend fun addTorrent(
        link: String,
        title: String? = null,
        posterUrl: String? = null,
        saveToDb: Boolean = true,
        serverUrlOverride: String? = null,
    ): AppResult<TorrServeTorrent> = withContext(ioDispatcher) {
        val cleanLink = link.trim()
        if (!isValidTorrentLink(cleanLink)) {
            return@withContext AppResult.Error(AppError.Parsing("Укажите корректную magnet-ссылку, infohash (40 hex) или HTTP(S) URL на .torrent"))
        }
        val base = resolveBaseUrl(serverUrlOverride)
            ?: return@withContext AppResult.Error(AppError.Unknown("Сначала укажите адрес TorrServe"))
        val auth = resolveAuthHeader(null, null)
        val payload = buildJsonObject {
            put("action", JsonPrimitive("add"))
            put("link", JsonPrimitive(cleanLink))
            if (!title.isNullOrBlank()) put("title", JsonPrimitive(title.trim()))
            if (!posterUrl.isNullOrBlank()) put("poster", JsonPrimitive(posterUrl.trim()))
            put("save_to_db", JsonPrimitive(saveToDb))
        }.toString()

        try {
            val req = Request.Builder()
                .url("$base/torrents")
                .apply { if (auth != null) header("Authorization", auth) }
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val added = directClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Error(AppError.Network("TorrServe не принял торрент: HTTP ${resp.code}"))
                }
                val body = resp.body.string()
                parseSingleTorrent(body, json)
                    ?: return@withContext AppResult.Error(AppError.Parsing("Не удалось разобрать ответ TorrServe"))
            }
            // Если список файлов ещё пуст (метаданные подгружаются), делаем get-запрос для получения file_stats.
            if (added.files.isEmpty() && added.hash.isNotBlank()) {
                val refreshed = getTorrent(added.hash, base, auth)
                if (refreshed != null && refreshed.files.isNotEmpty()) {
                    return@withContext AppResult.Success(refreshed)
                }
            }
            AppResult.Success(added)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            AppDiagnosticsLog.error("TorrServe", "Add torrent failed", e)
            AppResult.Error(AppError.Network("Ошибка добавления в TorrServe: ${e.message}", e))
        }
    }

    suspend fun removeTorrent(hash: String, serverUrlOverride: String? = null): AppResult<Unit> =
        withContext(ioDispatcher) {
            val base = resolveBaseUrl(serverUrlOverride)
                ?: return@withContext AppResult.Error(AppError.Unknown("TorrServe не настроен"))
            val auth = resolveAuthHeader(null, null)
            val payload = buildJsonObject {
                put("action", JsonPrimitive("rem"))
                put("hash", JsonPrimitive(hash.trim()))
            }.toString()
            try {
                val req = Request.Builder()
                    .url("$base/torrents")
                    .apply { if (auth != null) header("Authorization", auth) }
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                directClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Error(AppError.Network("TorrServe HTTP ${resp.code}"))
                    }
                    AppResult.Success(Unit)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                AppResult.Error(AppError.Network("Ошибка удаления торрента: ${e.message}", e))
            }
        }

    suspend fun buildStreamUrlAndHeaders(
        torrentHash: String,
        file: TorrServeFile,
        serverUrlOverride: String? = null,
    ): Pair<String, Map<String, String>>? {
        val base = resolveBaseUrl(serverUrlOverride) ?: return null
        val auth = resolveAuthHeader(null, null)
        val url = buildStreamUrl(base, torrentHash, file)
        val headers = if (auth != null) mapOf("Authorization" to auth) else emptyMap()
        return url to headers
    }

    private fun getTorrent(hash: String, base: String, auth: String?): TorrServeTorrent? {
        val payload = buildJsonObject {
            put("action", JsonPrimitive("get"))
            put("hash", JsonPrimitive(hash))
        }.toString()
        val req = Request.Builder()
            .url("$base/torrents")
            .apply { if (auth != null) header("Authorization", auth) }
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return runCatching {
            directClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) parseSingleTorrent(resp.body.string(), json) else null
            }
        }.getOrNull()
    }

    private suspend fun resolveBaseUrl(override: String?): String? {
        val raw = (override?.takeIf { it.isNotBlank() }
            ?: settingsRepository.userPreferences.first().torrServeUrl).trim()
        return normalizeServerUrl(raw)
    }

    private fun resolveAuthHeader(usernameOverride: String?, passwordOverride: String?): String? {
        val (storedUser, storedPass) = settingsRepository.getTorrServeCredentials()
        val user = (usernameOverride ?: storedUser).trim()
        val pass = passwordOverride ?: storedPass
        if (user.isBlank() && pass.isBlank()) return null
        return Credentials.basic(user, pass, Charsets.UTF_8)
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val HEX_40_REGEX = Regex("^[a-fA-F0-9]{40}$")
        private val BASE32_32_REGEX = Regex("^[A-Za-z2-7]{32}$")

        fun normalizeServerUrl(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return null
            val hasScheme = trimmed.contains("://")
            val withScheme = when {
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                hasScheme -> return null
                else -> "http://$trimmed"
            }
            if (withScheme.any { it.isWhitespace() }) return null
            return withScheme
        }

        fun isValidTorrentLink(link: String): Boolean {
            val trimmed = link.trim()
            return trimmed.startsWith("magnet:?", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) ||
                HEX_40_REGEX.matches(trimmed) ||
                BASE32_32_REGEX.matches(trimmed)
        }

        fun buildStreamUrl(baseUrl: String, torrentHash: String, file: TorrServeFile): String {
            val cleanBase = baseUrl.trimEnd('/')
            val encodedFile = URLEncoder.encode(file.fileName.ifBlank { "video.mkv" }, "UTF-8")
                .replace("+", "%20")
            val encodedHash = URLEncoder.encode(torrentHash.trim(), "UTF-8")
            return "$cleanBase/stream/$encodedFile?link=$encodedHash&index=${file.id}&play"
        }

        internal fun parseTorrentsArray(rawJson: String, json: Json): List<TorrServeTorrent> {
            val elem = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return emptyList()
            val arr = runCatching { elem.jsonArray }.getOrNull() ?: return emptyList()
            return arr.mapNotNull { parseTorrentObject(it, json) }
        }

        internal fun parseSingleTorrent(rawJson: String, json: Json): TorrServeTorrent? {
            val elem = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return null
            return parseTorrentObject(elem, json)
        }

        private fun parseTorrentObject(element: JsonElement, json: Json): TorrServeTorrent? {
            val obj = runCatching { element.jsonObject }.getOrNull() ?: return null
            val hash = obj["hash"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (hash.isBlank()) return null
            val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                ?: obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                ?: hash.take(12)
            val poster = obj["poster"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            val size = obj["torrent_size"]?.jsonPrimitive?.longOrNull ?: 0L

            // В TorrServe file_stats может лежать либо в корне, либо внутри JSON-строки `data.TorrServer.Files`.
            val directFiles = parseFileStats(obj["file_stats"])
            val nestedFiles = if (directFiles.isEmpty()) {
                val dataStr = obj["data"]?.jsonPrimitive?.contentOrNull
                val dataObj = dataStr?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
                val tsObj = dataObj?.get("TorrServer")?.let { runCatching { it.jsonObject }.getOrNull() }
                parseFileStats(tsObj?.get("Files"))
            } else {
                emptyList()
            }
            val files = (if (directFiles.isNotEmpty()) directFiles else nestedFiles)

            return TorrServeTorrent(
                hash = hash,
                title = title,
                posterUrl = poster,
                sizeBytes = size,
                files = files,
            )
        }

        private fun parseFileStats(element: JsonElement?): List<TorrServeFile> {
            val arr = element?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
            return arr.mapIndexedNotNull { idx, item ->
                val obj = runCatching { item.jsonObject }.getOrNull() ?: return@mapIndexedNotNull null
                val id = obj["id"]?.jsonPrimitive?.intOrNull ?: (idx + 1)
                val path = obj["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val length = obj["length"]?.jsonPrimitive?.longOrNull ?: 0L
                if (path.isBlank()) null else TorrServeFile(id = id, path = path, lengthBytes = length)
            }
        }
    }
}
