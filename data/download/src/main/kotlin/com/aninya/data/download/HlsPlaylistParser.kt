package com.aninya.data.download

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

data class HlsVariant(
    val url: String,
    val bandwidth: Long,
    val resolutionHeight: Int?,
    val audioGroupId: String? = null,
    val audioPlaylistUrl: String? = null,
)

data class HlsAudioTrack(
    val groupId: String,
    val name: String,
    val language: String? = null,
    val uri: String,
    val isDefault: Boolean = false,
    val autoSelect: Boolean = false,
)

data class HlsByteRange(
    val length: Long,
    val offset: Long,
) {
    val endInclusive: Long
        get() = offset + length - 1L

    fun toHttpRangeHeader(): String = "bytes=$offset-$endInclusive"
}

data class HlsMapSegment(
    val url: String,
    val byteRange: HlsByteRange? = null,
) {
    val key: String
        get() = if (byteRange != null) "$url#${byteRange.offset}:${byteRange.length}" else url
}

data class HlsSegment(
    val url: String,
    val byteRange: HlsByteRange? = null,
    val mapUrl: String? = null,
    val mapByteRange: HlsByteRange? = null,
    val keyUrl: String? = null,
)

internal val HlsMediaPlaylist.initSegmentUrls: List<String> get() = initSegments.map { it.url }.distinct()

data class HlsMediaPlaylist(
    val initSegmentUrl: String? = null,
    val initSegments: List<HlsMapSegment> = emptyList(),
    val segmentUrls: List<String> = emptyList(),
    val segments: List<HlsSegment> = emptyList(),
    val keyUrls: List<String> = emptyList(),
    val hasEncryptionKey: Boolean = false,
    val hasByteRanges: Boolean = false,
)

/**
 * Парсер HLS (`.m3u8`) плейлистов (Master и Media) для докачки сегментов через OkHttpClient
 * и генерации полностью автономного локального офлайн-плейлиста для `libmpv`.
 * Поддерживает `#EXT-X-MEDIA:TYPE=AUDIO`, `#EXT-X-BYTERANGE`, множественные `#EXT-X-MAP`,
 * а также inline `data:` URI для AES-128 ключей.
 */
object HlsPlaylistParser {

    private val BANDWIDTH_REGEX = Regex("BANDWIDTH=(\\d+)")
    private val RESOLUTION_REGEX = Regex("RESOLUTION=\\d+x(\\d+)")
    private val URI_ATTR_REGEX = Regex("URI=\"([^\"]+)\"")
    private val BYTERANGE_ATTR_REGEX = Regex("BYTERANGE=\"([^\"]+)\"")
    private val BYTERANGE_REMOVE_REGEX = Regex(",?\\s*BYTERANGE=\"[^\"]+\"", RegexOption.IGNORE_CASE)
    private val AUDIO_GROUP_REGEX = Regex("AUDIO=\"([^\"]+)\"")
    private val GROUP_ID_REGEX = Regex("GROUP-ID=\"([^\"]+)\"")
    private val NAME_ATTR_REGEX = Regex("NAME=\"([^\"]+)\"")
    private val LANG_ATTR_REGEX = Regex("LANGUAGE=\"([^\"]+)\"")
    private val DEFAULT_ATTR_REGEX = Regex("DEFAULT=(YES|NO)", RegexOption.IGNORE_CASE)
    private val AUTOSELECT_ATTR_REGEX = Regex("AUTOSELECT=(YES|NO)", RegexOption.IGNORE_CASE)
    private val TYPE_AUDIO_REGEX = Regex("TYPE=AUDIO(?:,|\\s|$)", RegexOption.IGNORE_CASE)

    /**
     * Определяет, является ли поток HLS-плейлистом по URL, HTTP `Content-Type` или префиксу тела (`#EXTM3U`),
     * даже если URL не оканчивается на `.m3u8`.
     */
    fun isHlsContent(url: String, contentType: String?, bodyPrefix: String?): Boolean {
        val trimmedBody = bodyPrefix?.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (trimmedBody != null && trimmedBody.startsWith("#EXTM3U")) {
            return true
        }
        val ct = contentType?.lowercase().orEmpty()
        if (ct.contains("mpegurl") || ct.contains("vnd.apple.mpegurl")) {
            return true
        }
        val cleanPath = url.substringBefore('#').substringBefore('?').lowercase()
        return cleanPath.endsWith(".m3u8") || cleanPath.endsWith(".m3u") || url.contains(".m3u8", ignoreCase = true)
    }

    fun isMasterPlaylist(content: String): Boolean =
        content.contains("#EXT-X-STREAM-INF", ignoreCase = true)

    fun parseMasterVariants(content: String, baseUrl: String): List<HlsVariant> {
        val lines = content.lineSequence().map { it.trim() }.toList()
        val variants = mutableListOf<HlsVariant>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val bw = BANDWIDTH_REGEX.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val height = RESOLUTION_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val audioGroupId = AUDIO_GROUP_REGEX.find(line)?.groupValues?.getOrNull(1)
                var j = i + 1
                while (j < lines.size && (lines[j].isEmpty() || lines[j].startsWith("#"))) {
                    j++
                }
                if (j < lines.size) {
                    variants += HlsVariant(
                        url = resolveUrl(baseUrl, lines[j]),
                        bandwidth = bw,
                        resolutionHeight = height,
                        audioGroupId = audioGroupId,
                        audioPlaylistUrl = parseMasterAudioTracks(content, baseUrl)
                            .filter { it.groupId == audioGroupId }.maxByOrNull { it.isDefault }?.uri,
                    )
                    i = j
                }
            }
            i++
        }
        return variants.sortedByDescending { it.resolutionHeight ?: (it.bandwidth / 1000L).toInt() }
    }

    fun parseMasterAudioTracks(content: String, baseUrl: String): List<HlsAudioTrack> {
        val tracks = mutableListOf<HlsAudioTrack>()
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("#EXT-X-MEDIA", ignoreCase = true)) continue
            if (!TYPE_AUDIO_REGEX.containsMatchIn(line)) continue
            val uriRaw = URI_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1) ?: continue
            val groupId = GROUP_ID_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty()
            val name = NAME_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty().ifBlank { "Audio" }
            val language = LANG_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)
            val isDefault = DEFAULT_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)?.equals("YES", ignoreCase = true) == true
            val autoSelect = AUTOSELECT_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)?.equals("YES", ignoreCase = true) == true
            tracks += HlsAudioTrack(
                groupId = groupId,
                name = name,
                language = language,
                uri = resolveUrl(baseUrl, uriRaw),
                isDefault = isDefault,
                autoSelect = autoSelect,
            )
        }
        return tracks
    }

    fun selectAudioTrackForVariant(
        variant: HlsVariant,
        audioTracks: List<HlsAudioTrack>,
    ): HlsAudioTrack? {
        if (audioTracks.isEmpty()) return null
        val groupCandidates = if (!variant.audioGroupId.isNullOrBlank()) {
            audioTracks.filter { it.groupId == variant.audioGroupId }.ifEmpty { audioTracks }
        } else {
            audioTracks
        }
        return groupCandidates.firstOrNull { it.isDefault }
            ?: groupCandidates.firstOrNull { it.autoSelect }
            ?: groupCandidates.firstOrNull()
    }

    fun parseMediaPlaylist(content: String, baseUrl: String): HlsMediaPlaylist {
        var currentMap: HlsMapSegment? = null
        val initSegmentsMap = LinkedHashMap<String, HlsMapSegment>()
        var currentKeyUrl: String? = null
        var encrypted = false
        var hasByteRanges = false
        val keyUrls = linkedSetOf<String>()
        val segments = mutableListOf<HlsSegment>()

        var pendingByteRange: HlsByteRange? = null
        val lastRangeEndByUri = HashMap<String, Long>()
        var lastAnyRangeEnd = 0L

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MAP", ignoreCase = true) -> {
                    URI_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)?.let { uri ->
                        val resolvedMapUrl = resolveUrl(baseUrl, uri)
                        val mapRange = BYTERANGE_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)
                            ?.let { parseByteRange(it, previousEndExclusive = 0L) }
                        if (mapRange != null) hasByteRanges = true
                        val mapSeg = HlsMapSegment(url = resolvedMapUrl, byteRange = mapRange)
                        currentMap = mapSeg
                        initSegmentsMap.putIfAbsent(mapSeg.key, mapSeg)
                    }
                }
                line.startsWith("#EXT-X-KEY", ignoreCase = true) -> {
                    if (line.contains("METHOD=NONE", ignoreCase = true)) {
                        currentKeyUrl = null
                    } else {
                        encrypted = true
                        URI_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)?.let { uri ->
                            val resolved = resolveUrl(baseUrl, uri)
                            currentKeyUrl = resolved
                            keyUrls += resolved
                        }
                    }
                }
                line.startsWith("#EXT-X-BYTERANGE:", ignoreCase = true) -> {
                    val spec = line.substringAfter(':').trim()
                    pendingByteRange = parseByteRange(spec, previousEndExclusive = lastAnyRangeEnd)
                    if (pendingByteRange != null) hasByteRanges = true
                }
                line.startsWith("#") -> Unit
                else -> {
                    val resolvedSegUrl = resolveUrl(baseUrl, line)
                    val segRange = pendingByteRange?.let { rawRange ->
                        // Если offset не был указан явно в #EXT-X-BYTERANGE, привязываем к концу предыдущего диапазона того же URI.
                        val prevEndForUri = lastRangeEndByUri[resolvedSegUrl]
                        if (prevEndForUri != null && rawRange.offset == lastAnyRangeEnd && prevEndForUri != lastAnyRangeEnd) {
                            HlsByteRange(length = rawRange.length, offset = prevEndForUri)
                        } else {
                            rawRange
                        }
                    }
                    if (segRange != null) {
                        val nextEnd = segRange.offset + segRange.length
                        lastRangeEndByUri[resolvedSegUrl] = nextEnd
                        lastAnyRangeEnd = nextEnd
                    }
                    pendingByteRange = null
                    segments += HlsSegment(
                        url = resolvedSegUrl,
                        byteRange = segRange,
                        mapUrl = currentMap?.url,
                        mapByteRange = currentMap?.byteRange,
                        keyUrl = currentKeyUrl,
                    )
                }
            }
        }
        val initList = initSegmentsMap.values.toList()
        return HlsMediaPlaylist(
            initSegmentUrl = initList.firstOrNull()?.url,
            initSegments = initList,
            segmentUrls = segments.map { it.url },
            segments = segments,
            keyUrls = keyUrls.toList(),
            hasEncryptionKey = encrypted,
            hasByteRanges = hasByteRanges,
        )
    }

    /**
     * Переписывает сетевой media-плейлист `.m3u8` на локальные относительные файлы
     * (`init_0.mp4`, `key_0.bin`, `seg_00000.m4s`) для мгновенного офлайн-воспроизведения в `libmpv`.
     * Удаляет `#EXT-X-BYTERANGE` и `BYTERANGE="..."` на `#EXT-X-MAP`, так как каждый сегмент сохранён отдельным файлом.
     */
    fun rewriteForOffline(
        content: String,
        baseUrl: String,
        initLocalName: String?,
        keyUrlToLocalName: Map<String, String>,
        segmentLocalNames: List<String>,
        mapKeyToLocalName: Map<String, String> = emptyMap(),
        keepRanges: Boolean = false,
    ): String {
        var segmentIdx = 0
        val out = buildList {
            for (rawLine in content.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                when {
                    line.startsWith("#EXT-X-BYTERANGE", ignoreCase = true) -> {
                        if (keepRanges) add(line)
                    }
                    line.startsWith("#EXT-X-MAP", ignoreCase = true) -> {
                        val rawUri = URI_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)
                        val resolvedUrl = rawUri?.let { resolveUrl(baseUrl, it) }
                        val mapRange = BYTERANGE_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)
                            ?.let { parseByteRange(it, previousEndExclusive = 0L) }
                        val mapKey = resolvedUrl?.let { HlsMapSegment(it, mapRange).key }
                        val localMap = mapKey?.let { mapKeyToLocalName[it] } ?: resolvedUrl?.let { mapKeyToLocalName[it] } ?: initLocalName
                        if (localMap != null) {
                            val rewrittenMap = URI_ATTR_REGEX.replace(line, "URI=\"$localMap\"")
                            val withoutRange = BYTERANGE_REMOVE_REGEX.replace(rewrittenMap, "")
                            add(if (keepRanges) rewrittenMap else withoutRange)
                        } else {
                            add(line)
                        }
                    }
                    line.startsWith("#EXT-X-KEY", ignoreCase = true) -> {
                        val match = URI_ATTR_REGEX.find(line)
                        val resolved = match?.groupValues?.getOrNull(1)?.let { resolveUrl(baseUrl, it) }
                        val localKey = resolved?.let { keyUrlToLocalName[it] }
                        if (localKey != null) {
                            add(URI_ATTR_REGEX.replace(line, "URI=\"$localKey\""))
                        } else {
                            add(line)
                        }
                    }
                    line.startsWith("#") -> add(line)
                    else -> {
                        val localName = segmentLocalNames.getOrNull(segmentIdx)
                        if (localName != null) {
                            add(localName)
                        }
                        segmentIdx++
                    }
                }
            }
            if (none { it.equals("#EXT-X-ENDLIST", ignoreCase = true) }) {
                add("#EXT-X-ENDLIST")
            }
        }
        return out.joinToString("\n")
    }

    /**
     * Генерирует локальный master-плейлист для `libmpv`, объединяющий локальный видео-плейлист
     * и отдельную аудиодорожку из `#EXT-X-MEDIA:TYPE=AUDIO`.
     */
    fun buildOfflineMasterPlaylist(
        videoPlaylistName: String,
        audioPlaylistName: String,
        audioName: String = "Audio",
        audioLanguage: String? = null,
        bandwidth: Long = 2_000_000L,
    ): String {
        val safeName = audioName.replace("\"", "'")
        val langPart = audioLanguage?.takeIf { it.isNotBlank() }?.let { ",LANGUAGE=\"$it\"" }.orEmpty()
        return buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:7")
            appendLine("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"$safeName\"$langPart,DEFAULT=YES,AUTOSELECT=YES,URI=\"$audioPlaylistName\"")
            appendLine("#EXT-X-STREAM-INF:BANDWIDTH=${bandwidth.coerceAtLeast(100_000L)},AUDIO=\"aud\"")
            append(videoPlaylistName)
        }
    }

    fun parseByteRange(spec: String, previousEndExclusive: Long = 0L): HlsByteRange? {
        val clean = spec.trim()
        if (clean.isEmpty()) return null
        val parts = clean.split('@', limit = 2)
        val length = parts[0].trim().toLongOrNull() ?: return null
        if (length <= 0L) return null
        val offset = if (parts.size == 2) {
            parts[1].trim().toLongOrNull() ?: return null
        } else {
            previousEndExclusive
        }
        if (offset < 0L) return null
        return HlsByteRange(length = length, offset = offset)
    }

    /**
     * Декодирует inline `data:` URI (например `data:text/plain;base64,...` или `data:application/octet-stream;base64,...`)
     * для AES-128 ключей в HLS.
     */
    fun decodeDataUri(uri: String): ByteArray? {
        val trimmed = uri.trim()
        if (!trimmed.startsWith("data:", ignoreCase = true)) return null
        val commaIdx = trimmed.indexOf(',')
        if (commaIdx < 0) return null
        val meta = trimmed.substring(5, commaIdx)
        val payload = trimmed.substring(commaIdx + 1)
        return runCatching {
            if (meta.contains(";base64", ignoreCase = true)) {
                Base64.getDecoder().decode(payload.replace("\\s+".toRegex(), ""))
            } else {
                URLDecoder.decode(payload, StandardCharsets.UTF_8.name()).toByteArray(StandardCharsets.ISO_8859_1)
            }
        }.getOrNull()
    }

    fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String {
        val target = relativeOrAbsolute.trim()
        if (target.isEmpty()) return target
        if (
            target.startsWith("http://", ignoreCase = true) ||
            target.startsWith("https://", ignoreCase = true) ||
            target.startsWith("data:", ignoreCase = true)
        ) {
            return target
        }
        baseUrl.toHttpUrlOrNull()?.resolve(target)?.toString()?.let { return it }
        return runCatching { URI(baseUrl).resolve(target).toString() }.getOrDefault(target)
    }
}

