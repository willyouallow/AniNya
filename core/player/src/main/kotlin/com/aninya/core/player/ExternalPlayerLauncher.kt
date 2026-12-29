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
        val isLocalPath = stream.url.startsWith("/") || stream.url.startsWith("file://")
        val targetUri: Uri = if (isLocalPath) {
            val path = stream.url.removePrefix("file://")
            val file = File(path)
            if (!file.exists()) return false
            runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull() ?: return false
        } else {
            Uri.parse(stream.url)
        }

        val mime = when {
            stream.url.contains(".m3u8", ignoreCase = true) -> "application/vnd.apple.mpegurl"
            stream.url.endsWith(".mkv", ignoreCase = true) -> "video/x-matroska"
            stream.url.endsWith(".ts", ignoreCase = true) -> "video/mp2t"
            else -> "video/*"
        }

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(targetUri, mime)
            putExtra("title", title)
            if (isLocalPath) {
                clipData = ClipData.newRawUri(title, targetUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (positionMs > 0L) {
                // MX Player / mpv-android поддерживают position в миллисекундах (Int)
                putExtra("position", positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                putExtra("return_result", false)
            }
            if (!isLocalPath && stream.headers.isNotEmpty()) {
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
            if (isLocalPath) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}
