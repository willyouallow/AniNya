package com.aninya.data.download

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeLabel
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.net.URLEncoder

/**
 * Создаёт каналы уведомлений AniNya и формирует:
 * - тихие Foreground-уведомления о прогрессе скачивания серий;
 * - Rich-уведомления о выходе новой серии строго в любимой студии с кнопками «Смотреть» и «Скачать».
 */
object AniNyaNotificationHelper {

    const val CHANNEL_DOWNLOADS = "aninya_downloads"
    const val CHANNEL_NEW_EPISODES = "aninya_new_episodes"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val downloadsChannel = NotificationChannel(
            CHANNEL_DOWNLOADS,
            appText(TextRes.string.aninya_episode_downloads),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = appText(TextRes.string.aninya_progress_of_episode_downloads_and_remuxing)
            setShowBadge(false)
        }
        val episodesChannel = NotificationChannel(
            CHANNEL_NEW_EPISODES,
            appText(TextRes.string.aninya_new_episodes_from_my_studio),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = appText(TextRes.string.aninya_notify_me_when_a_new_episode_is)
        }
        manager.createNotificationChannel(downloadsChannel)
        manager.createNotificationChannel(episodesChannel)
    }

    fun buildDownloadNotification(
        context: Context,
        title: String,
        subtitle: String,
        progressPercent: Int,
        indeterminate: Boolean = false,
    ): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .build()
    }

    fun canPostEpisodes(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }

        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        if (manager.getNotificationChannel(CHANNEL_NEW_EPISODES)?.importance == NotificationManager.IMPORTANCE_NONE) {
            return false
        }
        return true
    }

    fun postNewEpisodeNotification(
        context: Context,
        animeId: String,
        animeTitle: String,
        episodeNumber: Int,
        providerId: String,
        voiceover: String,
        posterBitmap: Bitmap? = null,
        profileId: String = com.aninya.core.common.LocalProfile.DEFAULT_ID,
    ): Boolean {
        ensureChannels(context)
        if (!canPostEpisodes(context)) return false

        val encAnime = URLEncoder.encode(animeId, "UTF-8")
        val encProvider = URLEncoder.encode(providerId, "UTF-8")
        val encVoice = URLEncoder.encode(voiceover, "UTF-8")

        val watchUri = Uri.parse("aninya://watch?animeId=$encAnime&ep=$episodeNumber&provider=$encProvider&voiceover=$encVoice&profile=$profileId")
        val downloadUri = Uri.parse("aninya://download?animeId=$encAnime&ep=$episodeNumber&provider=$encProvider&voiceover=$encVoice&profile=$profileId")

        val notifId = ("$profileId:$animeId:$episodeNumber:$providerId:$voiceover").hashCode()
        val activity = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return false
        val watchIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(Intent.ACTION_VIEW, watchUri).setComponent(activity)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val downloadIntent = PendingIntent.getActivity(
            context,
            notifId + 1,
            Intent(Intent.ACTION_VIEW, downloadUri).setComponent(activity)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val bodyText = appText(TextRes.string.aninya_episode_is_available, episodeNumber.episodeLabel(), voiceover)
        val builder = NotificationCompat.Builder(context, CHANNEL_NEW_EPISODES)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(animeTitle)
            .setContentText(bodyText)
            .setAutoCancel(true)
            .setContentIntent(watchIntent)
            .addAction(android.R.drawable.ic_media_play, appText(TextRes.string.aninya_watch), watchIntent)
            .addAction(android.R.drawable.stat_sys_download, appText(TextRes.string.aninya_download), downloadIntent)

        if (posterBitmap != null) {
            builder.setLargeIcon(posterBitmap)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(posterBitmap)
                    .bigLargeIcon(null as Bitmap?)
                    .setSummaryText(bodyText),
            )
        }

        val manager = NotificationManagerCompat.from(context)
        return try {
            manager.notify(notifId, builder.build())
            true
        } catch (_: SecurityException) {
            // Permission may be revoked while the notification is being built.
            false
        }
    }
}
