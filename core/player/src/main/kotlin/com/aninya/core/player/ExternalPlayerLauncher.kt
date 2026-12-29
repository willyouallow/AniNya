package com.aninya.core.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.aninya.core.model.VideoStream
import java.io.File

/**
 * Запускает видеопоток во внешнем плеере (MPV, VLC, MX Player и др.)
 * с передачей HTTP-заголовков, названия серии, текущей позиции и FileProvider URI для офлайн-файлов.
 */
object ExternalPlayerLauncher {

    fun openStream(
        context: Context,
        stream: VideoStream,
        title: String,
        positionMs: Long = 0L,
    ): Boolean {
        val rawUrl = stream.url.trim()
        val isContentUri = rawUrl.startsWith("content://", ignoreCase = true)
        val isLocalPath = rawUrl.startsWith("/") || rawUrl.startsWith("file://", ignoreCase = true)
        val grantReadPermission = isLocalPath || isContentUri

        val targetUri: Uri = when {
            isContentUri -> Uri.parse(rawUrl)
            isLocalPath -> {
                val decodedPath = decodeLocalFilePath(rawUrl) ?: return false
                val file = File(decodedPath)
                if (!file.exists()) return false
                runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull() ?: return false
            }
            else -> Uri.parse(rawUrl)
        }

        val mime = when {
            rawUrl.contains(".m3u8", ignoreCase = true) -> "application/vnd.apple.mpegurl"
            rawUrl.endsWith(".mkv", ignoreCase = true) -> "video/x-matroska"
            rawUrl.endsWith(".ts", ignoreCase = true) -> "video/mp2t"
            rawUrl.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
            else -> "video/*"
        }

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(targetUri, mime)
            putExtra("title", title)
            if (grantReadPermission) {
                clipData = ClipData.newRawUri(title, targetUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (positionMs > 0L) {
                // MX Player / mpv-android поддерживают position в миллисекундах (Int)
                putExtra("position", positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                putExtra("return_result", false)
            }
            if (!grantReadPermission && stream.headers.isNotEmpty()) {
                // Формат MX Player & mpv-android: чередующийся массив [key1, val1, key2, val2]
                val flatHeaders = stream.headers.entries
                    .flatMap { (k, v) -> listOf(k, v) }
                    .toTypedArray()
                putExtra("headers", flatHeaders)
                // Формат некоторых форков VLC/Next Player: "Key: Value"
                val lineHeaders = stream.headers.entries
                    .map { (k, v) -> "$k: $v" }
                    .toTypedArray()
                putExtra("http_headers", lineHeaders)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val chooser = Intent.createChooser(intent, appText(TextRes.string.aninya_open_in_an_external_player)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (grantReadPermission) {
                clipData = ClipData.newRawUri(title, targetUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    internal fun decodeLocalFilePath(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.startsWith("/")) return trimmed
        if (!trimmed.startsWith("file://", ignoreCase = true)) return null
        // Uri.parse(...).path корректно декодирует percent-encoded символы (%20 и кириллицу)
        // и отбрасывает возможные query/fragment.
        val parsedPath = runCatching { Uri.parse(trimmed).path }.getOrNull()
        if (!parsedPath.isNullOrBlank()) return parsedPath
        val stripped = trimmed.removePrefix("file://").removePrefix("FILE://").substringBefore('?').substringBefore('#')
        return runCatching { Uri.decode(stripped) }.getOrDefault(stripped).takeIf { it.isNotBlank() }
    }
}
