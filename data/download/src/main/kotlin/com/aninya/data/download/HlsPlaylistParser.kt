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
    val hasEncryptionKey: Boolean = false,
)

/**
 * Лёгкий парсер HLS (.m3u8) плейлистов (Master и Media) для докачки сегментов через наш OkHttpClient.
 */
object HlsPlaylistParser {

    private val BANDWIDTH_REGEX = Regex("BANDWIDTH=(\\d+)")
    private val RESOLUTION_REGEX = Regex("RESOLUTION=\\d+x(\\d+)")
    private val MAP_URI_REGEX = Regex("URI=\"([^\"]+)\"")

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
        val segments = mutableListOf<String>()

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MAP", ignoreCase = true) -> {
                    MAP_URI_REGEX.find(line)?.groupValues?.getOrNull(1)?.let { uri ->
                        initUrl = resolveUrl(baseUrl, uri)
                    }
                }
                line.startsWith("#EXT-X-KEY", ignoreCase = true) -> {
                    if (!line.contains("METHOD=NONE", ignoreCase = true)) {
                        encrypted = true
                    }
                }
                line.startsWith("#") -> Unit
                else -> segments += resolveUrl(baseUrl, line)
            }
        }
        return HlsMediaPlaylist(
            initSegmentUrl = initUrl,
            segmentUrls = segments,
            hasEncryptionKey = encrypted,
        )
    }

    fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String {
        val target = relativeOrAbsolute.trim()
        if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
            return target
        }
        return runCatching { URI(baseUrl).resolve(target).toString() }.getOrDefault(target)
    }
}
