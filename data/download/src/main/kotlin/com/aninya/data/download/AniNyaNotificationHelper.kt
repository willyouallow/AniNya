package com.aninya.data.download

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
            "Загрузки серий",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Прогресс офлайн-загрузки и ремукса серий"
            setShowBadge(false)
        }
        val episodesChannel = NotificationChannel(
            CHANNEL_NEW_EPISODES,
            "Новые серии (моя студия)",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Уведомления о выходе новых серий онгоингов строго в выбранной озвучке"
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

    fun postNewEpisodeNotification(
        context: Context,
        animeId: String,
        animeTitle: String,
        episodeNumber: Int,
        providerId: String,
        voiceover: String,
        posterBitmap: Bitmap? = null,
    ) {
        ensureChannels(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val encAnime = URLEncoder.encode(animeId, "UTF-8")
        val encProvider = URLEncoder.encode(providerId, "UTF-8")
        val encVoice = URLEncoder.encode(voiceover, "UTF-8")

        val watchUri = Uri.parse("aninya://watch?animeId=$encAnime&ep=$episodeNumber&provider=$encProvider&voiceover=$encVoice")
        val downloadUri = Uri.parse("aninya://download?animeId=$encAnime&ep=$episodeNumber&provider=$encProvider&voiceover=$encVoice")

        val notifId = ("$animeId:$episodeNumber:$voiceover").hashCode()
        val watchIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(Intent.ACTION_VIEW, watchUri).setPackage(context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val downloadIntent = PendingIntent.getActivity(
            context,
            notifId + 1,
            Intent(Intent.ACTION_VIEW, downloadUri).setPackage(context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val bodyText = "Вышла $episodeNumber серия ($voiceover)"
        val builder = NotificationCompat.Builder(context, CHANNEL_NEW_EPISODES)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(animeTitle)
            .setContentText(bodyText)
            .setAutoCancel(true)
            .setContentIntent(watchIntent)
            .addAction(android.R.drawable.ic_media_play, "Смотреть", watchIntent)
            .addAction(android.R.drawable.stat_sys_download, "Скачать", downloadIntent)

        if (posterBitmap != null) {
            builder.setLargeIcon(posterBitmap)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(posterBitmap)
                    .bigLargeIcon(null as Bitmap?)
                    .setSummaryText(bodyText),
            )
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
        }
    }
}
