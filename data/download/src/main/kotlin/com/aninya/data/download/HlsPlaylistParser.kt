package com.aninya.data.download

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import java.net.URI

data class HlsVariant(
    val url: String,
    val bandwidth: Long,
    val resolutionHeight: Int?,
    val audioPlaylistUrl: String? = null,
)

data class HlsMediaPlaylist(
    val initSegmentUrls: List<String> = emptyList(),
    val segmentUrls: List<String> = emptyList(),
    val keyUrls: List<String> = emptyList(),
    val hasEncryptionKey: Boolean = false,
) {
    val initSegmentUrl: String? get() = initSegmentUrls.firstOrNull()
}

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
        val audio = lines.filter { it.startsWith("#EXT-X-MEDIA:") && "TYPE=AUDIO" in it }
            .sortedByDescending { "DEFAULT=YES" in it }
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
                    val group = Regex("""AUDIO="([^"]+)"""").find(line)?.groupValues?.get(1)
                    val audioUrl = group?.let { name ->
                        audio.firstOrNull { "GROUP-ID=\"$name\"" in it }
                            ?.let { URI_ATTR_REGEX.find(it)?.groupValues?.get(1) }
                            ?.let { resolveUrl(baseUrl, it) }
                    }
                    variants += HlsVariant(
                        audioPlaylistUrl = audioUrl,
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
        val initUrls = linkedSetOf<String>()
        var encrypted = false
        val keyUrls = linkedSetOf<String>()
        val segments = mutableListOf<String>()

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MAP", ignoreCase = true) -> {
                    URI_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)?.let { uri ->
                        initUrls += resolveUrl(baseUrl, uri)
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
            initSegmentUrls = initUrls.toList(),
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
        initNames: Map<String, String> = emptyMap(),
    ): String {
        var segmentIdx = 0
        val out = buildList {
            for (rawLine in content.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                when {
                    line.startsWith("#EXT-X-MAP", ignoreCase = true) -> {
                        val uri = requireNotNull(URI_ATTR_REGEX.find(line)).groupValues[1]
                        val local = requireNotNull(initNames[resolveUrl(baseUrl, uri)] ?: initLocalName)
                        add(URI_ATTR_REGEX.replace(line, "URI=\"$local\""))
                    }
                    line.startsWith("#EXT-X-KEY", ignoreCase = true) -> {
                        val match = URI_ATTR_REGEX.find(line)
                        val resolved = match?.groupValues?.getOrNull(1)?.let { resolveUrl(baseUrl, it) }
                        val localKey = resolved?.let { keyUrlToLocalName[it] }
                        if (localKey != null) {
                            add(URI_ATTR_REGEX.replace(line, "URI=\"$localKey\""))
                        } else {
                            require("METHOD=NONE" in line) { appText(TextRes.string.aninya_local_hls_key_not_found) }
                            add(line)
                        }
                    }
                    line.startsWith("#") -> add(line)
                    else -> {
                        val localName = segmentLocalNames.getOrNull(segmentIdx)
                        add(requireNotNull(localName) { appText(TextRes.string.aninya_local_hls_segment_not_found) })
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
