package com.aninya.feature.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeLabel
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.aninya.core.model.Episode
import java.io.File
import java.io.FileOutputStream

enum class SleepTimerOption(
    private val labelRes: Int,
    val minutes: Int?,
) {
    OFF(TextRes.string.aninya_off, null),
    END_OF_EPISODE(TextRes.string.aninya_after_this_episode, null),
    MIN_15(TextRes.string.aninya_15_min, 15),
    MIN_30(TextRes.string.aninya_30_min, 30),
    MIN_45(TextRes.string.aninya_45_min, 45),
    MIN_60(TextRes.string.aninya_60_min, 60);

    val label: String get() = appText(labelRes)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepTimerDialog(
    selected: SleepTimerOption,
    remainingSec: Int?,
    onSelect: (SleepTimerOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xEB12121A),
            contentColor = Color.White,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_sleep_timer),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_close), tint = Color.White)
                    }
                }

                if (selected != SleepTimerOption.OFF) {
                    val statusText = when {
                        selected == SleepTimerOption.END_OF_EPISODE -> uiStrings.getString(TextRes.string.aninya_pause_when_the_current_episode_ends)
                        remainingSec != null -> {
                            val m = remainingSec / 60
                            val s = remainingSec % 60
                            uiStrings.getString(TextRes.string.aninya_remaining_02d_02d).format(m, s)
                        }
                        else -> ""
                    }
                    if (statusText.isNotBlank()) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SleepTimerOption.entries.forEach { opt ->
                        FilterChip(
                            selected = selected == opt,
                            onClick = {
                                onSelect(opt)
                                onDismiss()
                            },
                            label = { Text(opt.label) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScreenshotCaptureDialog(
    onCaptureClean: () -> Unit,
    onCaptureWithSubtitles: () -> Unit,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xEB12121A),
            contentColor = Color.White,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_frame_capture_libmpv),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_close), tint = Color.White)
                    }
                }

                Text(
                    text = uiStrings.getString(TextRes.string.aninya_save_a_video_frame_without_player_controls),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xBBFFFFFF),
                )

                Button(
                    onClick = {
                        onDismiss()
                        onCaptureClean()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(uiStrings.getString(TextRes.string.aninya_frame_without_subtitles))
                }
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onCaptureWithSubtitles()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(uiStrings.getString(TextRes.string.aninya_frame_with_subtitles))
                }
            }
        }
    }
}

@Composable
internal fun PlayerEpisodesDialog(
    episodes: List<Episode>,
    currentEpisodeNumber: Int?,
    onSelectEpisode: (Episode) -> Unit,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xEB12121A),
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_choose_episode, episodes.size),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_close), tint = Color.White)
                    }
                }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 68.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(episodes, key = { it.number }) { ep ->
                        val isCurrent = ep.number == currentEpisodeNumber
                        Surface(
                            onClick = {
                                onDismiss()
                                onSelectEpisode(ep)
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) MaterialTheme.colorScheme.primary else Color(0x28FFFFFF),
                        ) {
                            Text(
                                text = ep.number.episodeLabel(),
                                color = if (isCurrent) MaterialTheme.colorScheme.onPrimary else Color.White,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun persistScreenshotToGalleryAndGetShareUri(
    context: Context,
    cacheFile: File,
    animeTitle: String,
    episodeNumber: Int?,
): Uri? {
    if (!cacheFile.exists() || cacheFile.length() <= 0L) return null
    val safeName = animeTitle
        .replace(Regex("""[^\p{L}\p{N}_-]+"""), "_")
        .take(36)
        .ifBlank { "AniNya" }
    val displayName = "${safeName}_ep${episodeNumber ?: 0}_${System.currentTimeMillis()}.png"

    // Сохраняем копию в системную галерею Pictures/AniNya (Android 10+ MediaStore без лишних разрешений)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/AniNya")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val inserted = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (inserted != null) {
                resolver.openOutputStream(inserted)?.use { out ->
                    cacheFile.inputStream().use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(inserted, values, null, null)
            }
        }
    }

    return runCatching {
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            cacheFile,
        )
    }.getOrNull()
}

internal fun copyExternalSubtitleToCache(context: Context, uri: Uri): Pair<String, String>? = runCatching {
    val resolver = context.contentResolver
    var fileName = "external_sub.ass"
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { fileName = it }
            }
        }
    }
    val safeName = fileName.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
    val dir = File(context.cacheDir, "subtitles").apply { mkdirs() }
    val outFile = File(dir, "${System.currentTimeMillis()}_$safeName")
    resolver.openInputStream(uri)?.use { input ->
        FileOutputStream(outFile).use { output -> input.copyTo(output) }
    } ?: return null
    outFile.absolutePath to fileName
}.getOrNull()

internal fun copyExternalAudioToCache(context: Context, uri: Uri): Pair<String, String>? = runCatching {
    val resolver = context.contentResolver
    var fileName = "external_audio.mka"
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { fileName = it }
            }
        }
    }
    val safeName = fileName.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
    val dir = File(context.cacheDir, "audio_tracks").apply { mkdirs() }
    val outFile = File(dir, "${System.currentTimeMillis()}_$safeName")
    resolver.openInputStream(uri)?.use { input ->
        FileOutputStream(outFile).use { output -> input.copyTo(output) }
    } ?: return null
    outFile.absolutePath to fileName
}.getOrNull()
