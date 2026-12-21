package com.aninya.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.aninya.app.MainActivity
import com.aninya.app.R
import com.aninya.core.database.dao.ContinueWatchingRow
import com.aninya.core.database.dao.EpisodeProgressDao
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

/**
 * Лёгкий виджет рабочего стола «Продолжить просмотр» без сторонних зависимостей.
 */
class AniNyaWidgetProvider : AppWidgetProvider() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WidgetEntryPoint {
        fun episodeProgressDao(): EpisodeProgressDao
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val latest = runCatching {
                    val entryPoint = EntryPointAccessors.fromApplication(
                        appContext,
                        WidgetEntryPoint::class.java,
                    )
                    entryPoint.episodeProgressDao()
                        .observeContinueWatching(limit = 1)
                        .firstOrNull()
                        ?.firstOrNull()
                }.getOrNull()

                val views = buildRemoteViews(appContext, latest)
                appWidgetIds.forEach { widgetId ->
                    appWidgetManager.updateAppWidget(widgetId, views)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun buildRemoteViews(
        context: Context,
        latest: ContinueWatchingRow?,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_aninya)

        if (latest == null) {
            views.setTextViewText(R.id.widget_title, "Продолжить просмотр")
            views.setTextViewText(R.id.widget_subtitle, "Откройте AniNya, чтобы продолжить просмотр")
            views.setViewVisibility(R.id.widget_progress, View.GONE)
            views.setViewVisibility(R.id.widget_play_btn, View.GONE)

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                REQUEST_CODE_LAUNCH,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            return views
        }

        val anime = latest.anime
        val progress = latest.progress
        val title = anime.titleRu.ifBlank {
            anime.titleEn?.takeIf { it.isNotBlank() }
                ?: anime.titleRomaji?.takeIf { it.isNotBlank() }
                ?: "AniNya"
        }

        val progressPercent = if (!progress.isWatched && progress.durationMs > 0L) {
            ((progress.positionMs * 100L) / progress.durationMs).toInt().coerceIn(0, 100)
        } else {
            0
        }

        val voiceSuffix = progress.lastVoiceover
            ?.takeIf { it.isNotBlank() }
            ?.let { " · $it" }
            .orEmpty()

        val targetEpisode = if (progress.isWatched) progress.episodeNumber + 1 else progress.episodeNumber
        val subtitle = when {
            progress.isWatched -> "Далее: серия $targetEpisode$voiceSuffix"
            progressPercent > 0 -> "Серия ${progress.episodeNumber} · $progressPercent%$voiceSuffix"
            else -> "Серия ${progress.episodeNumber}$voiceSuffix"
        }

        views.setTextViewText(R.id.widget_title, title)
        views.setTextViewText(R.id.widget_subtitle, subtitle)

        if (progressPercent > 0) {
            views.setViewVisibility(R.id.widget_progress, View.VISIBLE)
            views.setProgressBar(R.id.widget_progress, 100, progressPercent, false)
        } else {
            views.setViewVisibility(R.id.widget_progress, View.GONE)
        }

        val deepLinkUri = Uri.parse("aninya://anime/${Uri.encode(anime.id)}")
        val openAnimeIntent = Intent(Intent.ACTION_VIEW, deepLinkUri).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_ANIME,
            openAnimeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

        // Прямая кнопка ▶ запускает нужную серию сразу в плеере
        views.setViewVisibility(R.id.widget_play_btn, View.VISIBLE)
        val watchUriBuilder = Uri.Builder()
            .scheme("aninya")
            .authority("watch")
            .appendQueryParameter("animeId", anime.id)
            .appendQueryParameter("ep", targetEpisode.toString())
            .appendQueryParameter("provider", progress.lastProviderId ?: "aniliberty")
        progress.lastVoiceover?.takeIf { it.isNotBlank() }?.let {
            watchUriBuilder.appendQueryParameter("voiceover", it)
        }
        val playIntent = Intent(Intent.ACTION_VIEW, watchUriBuilder.build()).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val playPendingIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_PLAY,
            playIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_play_btn, playPendingIntent)
        return views
    }

    companion object {
        private const val REQUEST_CODE_LAUNCH = 4101
        private const val REQUEST_CODE_ANIME = 4102
        private const val REQUEST_CODE_PLAY = 4103

        fun requestUpdate(context: Context) {
            runCatching {
                val appContext = context.applicationContext
                val manager = AppWidgetManager.getInstance(appContext)
                val component = ComponentName(appContext, AniNyaWidgetProvider::class.java)
                val ids = manager.getAppWidgetIds(component)
                if (ids.isNotEmpty()) {
                    val intent = Intent(appContext, AniNyaWidgetProvider::class.java).apply {
                        action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    }
                    appContext.sendBroadcast(intent)
                }
            }
        }
    }
}
