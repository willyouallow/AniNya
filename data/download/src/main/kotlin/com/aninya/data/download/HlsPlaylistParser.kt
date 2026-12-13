package com.aninya.data.download

import java.net.URI

data class HlsVariant(
    val url: String,
    val bandwidth: Long,
    val resolutionHeight: Int?,
)

data class HlsMediaPlaylist(
    val initSegmentUrl: String? = null,
    val segmentUrls: List<String> = emptyList(),
    val keyUrls: List<String> = emptyList(),
    val hasEncryptionKey: Boolean = false,
)

/**
 * Лёгкий парсер HLS (.m3u8) плейлистов (Master и Media) для докачки сегментов через наш OkHttpClient
 * и генерации полностью автономного локального офлайн-плейлиста для `libmpv`.
 */
object HlsPlaylistParser {

    private val BANDWIDTH_REGEX = Regex("BANDWIDTH=(\\d+)")
    private val RESOLUTION_REGEX = Regex("RESOLUTION=\\d+x(\\d+)")
    private val URI_ATTR_REGEX = Regex("URI=\"([^\"]+)\"")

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
                var j = i + 1
                while (j < lines.size && (lines[j].isEmpty() || lines[j].startsWith("#"))) {
                    j++
                }
                if (j < lines.size) {
                    variants += HlsVariant(
                        url = resolveUrl(baseUrl, lines[j]),
                        bandwidth = bw,
                        resolutionHeight = height,
                    )
                    i = j
                }
            }
            i++
        }
        return variants.sortedByDescending { it.resolutionHeight ?: (it.bandwidth / 1000L).toInt() }
    }

    fun parseMediaPlaylist(content: String, baseUrl: String): HlsMediaPlaylist {
        var initUrl: String? = null
        var encrypted = false
        val keyUrls = linkedSetOf<String>()
        val segments = mutableListOf<String>()

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MAP", ignoreCase = true) -> {
                    URI_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)?.let { uri ->
                        initUrl = resolveUrl(baseUrl, uri)
                    }
                }
                line.startsWith("#EXT-X-KEY", ignoreCase = true) -> {
                    if (!line.contains("METHOD=NONE", ignoreCase = true)) {
                        encrypted = true
                        URI_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)?.let { uri ->
                            keyUrls += resolveUrl(baseUrl, uri)
                        }
                    }
                }
                line.startsWith("#") -> Unit
                else -> segments += resolveUrl(baseUrl, line)
            }
        }
        return HlsMediaPlaylist(
            initSegmentUrl = initUrl,
            segmentUrls = segments,
            keyUrls = keyUrls.toList(),
            hasEncryptionKey = encrypted,
        )
    }

    /**
     * Переписывает сетевой media-плейлист `.m3u8` на локальные относительные файлы
     * (`init.mp4`, `key_0.bin`, `seg_00000.ts`) для мгновенного офлайн-воспроизведения в `libmpv`.
     */
    fun rewriteForOffline(
        content: String,
        baseUrl: String,
        initLocalName: String?,
        keyUrlToLocalName: Map<String, String>,
        segmentLocalNames: List<String>,
    ): String {
        var segmentIdx = 0
        val out = buildList {
            for (rawLine in content.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                when {
                    line.startsWith("#EXT-X-MAP", ignoreCase = true) && initLocalName != null -> {
                        add(URI_ATTR_REGEX.replace(line, "URI=\"$initLocalName\""))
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

    fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String {
        val target = relativeOrAbsolute.trim()
        if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
            return target
        }
        return runCatching { URI(baseUrl).resolve(target).toString() }.getOrDefault(target)
    }
}
