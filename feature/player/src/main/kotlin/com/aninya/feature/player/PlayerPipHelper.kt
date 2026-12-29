package com.aninya.feature.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.Icon
import androidx.core.content.ContextCompat
import android.os.Build
import android.util.Rational

/**
 * Управляет режимом «Картинка в картинке» (PiP): соотношением сторон,
 * RemoteAction-кнопками (Play/Pause, След. серия) и авто-входом на Android 12+.
 */
object PlayerPipHelper {

    const val ACTION_PIP_TOGGLE_PLAY = "com.aninya.player.action.PIP_TOGGLE_PLAY"
    const val ACTION_PIP_NEXT_EPISODE = "com.aninya.player.action.PIP_NEXT_EPISODE"

    fun isSupported(activity: Activity?): Boolean =
        activity != null && activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun buildParams(
        context: Context,
        videoWidth: Int,
        videoHeight: Int,
        isPlaying: Boolean,
        hasNextEpisode: Boolean,
        autoEnterEnabled: Boolean,
    ): PictureInPictureParams {
        val ratio = safeAspectRatio(videoWidth, videoHeight)
        val actions = buildList {
            val playPauseIcon = Icon.createWithResource(
                context,
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            )
            val playPauseTitle = if (isPlaying) appText(TextRes.string.aninya_pause) else appText(TextRes.string.aninya_play)
            val playPauseIntent = PendingIntent.getBroadcast(
                context,
                1001,
                Intent(ACTION_PIP_TOGGLE_PLAY).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            add(RemoteAction(playPauseIcon, playPauseTitle, playPauseTitle, playPauseIntent))

            if (hasNextEpisode) {
                val nextIcon = Icon.createWithResource(context, android.R.drawable.ic_media_next)
                val nextIntent = PendingIntent.getBroadcast(
                    context,
                    1002,
                    Intent(ACTION_PIP_NEXT_EPISODE).setPackage(context.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                add(RemoteAction(nextIcon, appText(TextRes.string.aninya_next_766), appText(TextRes.string.aninya_next_episode), nextIntent))
            }
        }

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .setActions(actions)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnterEnabled)
            val bounds = Rect()
            if ((context as? Activity)?.window?.decorView?.getGlobalVisibleRect(bounds) == true) {
                builder.setSourceRectHint(bounds)
            }
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    fun updateParams(
        activity: Activity?,
        videoWidth: Int,
        videoHeight: Int,
        isPlaying: Boolean,
        hasNextEpisode: Boolean,
        autoEnterEnabled: Boolean,
    ) {
        if (!isSupported(activity) || activity == null) return
        runCatching {
            activity.setPictureInPictureParams(
                buildParams(
                    context = activity,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight,
                    isPlaying = isPlaying,
                    hasNextEpisode = hasNextEpisode,
                    autoEnterEnabled = autoEnterEnabled,
                ),
            )
        }
    }

    fun enterPip(
        activity: Activity?,
        videoWidth: Int,
        videoHeight: Int,
        isPlaying: Boolean,
        hasNextEpisode: Boolean,
    ): Boolean {
        if (!isSupported(activity) || activity == null) return false
        return runCatching {
            activity.enterPictureInPictureMode(
                buildParams(
                    context = activity,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight,
                    isPlaying = isPlaying,
                    hasNextEpisode = hasNextEpisode,
                    autoEnterEnabled = isPlaying,
                ),
            )
        }.getOrDefault(false)
    }

    fun registerActionReceiver(
        context: Context,
        onTogglePlay: () -> Unit,
        onNextEpisode: () -> Unit,
    ): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    ACTION_PIP_TOGGLE_PLAY -> onTogglePlay()
                    ACTION_PIP_NEXT_EPISODE -> onNextEpisode()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_PIP_TOGGLE_PLAY)
            addAction(ACTION_PIP_NEXT_EPISODE)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        return receiver
    }

    private fun safeAspectRatio(width: Int, height: Int): Rational {
        if (width <= 0 || height <= 0) return Rational(16, 9)
        val ratio = width.toFloat() / height.toFloat()
        // Android требует соотношение сторон PiP строго в пределах [1/2.39, 2.39]
        return when {
            ratio < 0.45f -> Rational(9, 20)
            ratio > 2.35f -> Rational(21, 9)
            else -> Rational(width, height)
        }
    }
}
