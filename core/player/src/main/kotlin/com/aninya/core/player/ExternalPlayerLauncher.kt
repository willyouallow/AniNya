package com.aninya.core.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.aninya.core.model.VideoStream

/**
 * Запускает видеопоток во внешнем плеере (MPV, VLC, MX Player и др.)
 * с передачей HTTP-заголовков, названия серии и текущей позиции.
 */
object ExternalPlayerLauncher {

    fun openStream(
        context: Context,
        stream: VideoStream,
        title: String,
        positionMs: Long = 0L,
    ): Boolean {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(stream.url), "video/*")
            putExtra("title", title)
            if (positionMs > 0L) {
                // MX Player / mpv-android поддерживают position в миллисекундах (Int)
                putExtra("position", positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                putExtra("return_result", false)
            }
            if (stream.headers.isNotEmpty()) {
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

        val chooser = Intent.createChooser(intent, "Открыть во внешнем плеере").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}
