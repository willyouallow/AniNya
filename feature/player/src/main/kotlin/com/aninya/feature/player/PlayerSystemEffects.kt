package com.aninya.feature.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aninya.core.common.R as TextRes
import com.aninya.core.model.episodeLabel
import com.aninya.core.player.MpvPlayerEngine
import com.aninya.core.player.PlayerMediaSessionController
import com.aninya.core.player.PlayerState

/** Owns media controls, picture-in-picture and the window for one player instance. */
@Composable
internal fun PlayerSystemEffects(
    activity: Activity?,
    engine: MpvPlayerEngine,
    viewModel: PlayerViewModel,
    uiState: PlayerScreenUiState,
    playerState: PlayerState,
    isInPictureInPicture: Boolean,
    onRegisterUserLeaveHint: ((() -> Unit)?) -> Unit,
    cancelTemporarySubtitles: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val cancelSubtitles by rememberUpdatedState(cancelTemporarySubtitles)
    val latestHasNext by rememberUpdatedState(uiState.hasNextEpisode)
    val latestHasPrev by rememberUpdatedState(uiState.hasPreviousEpisode)
    val latestPlaying by rememberUpdatedState(playerState.isPlaying)
    val latestVideoWidth by rememberUpdatedState(playerState.videoWidth)
    val latestVideoHeight by rememberUpdatedState(playerState.videoHeight)
    val latestInPip by rememberUpdatedState(isInPictureInPicture)

    // Ставим на паузу и сохраняем прогресс при уходе в фон (кроме режима PiP).
    DisposableEffect(lifecycleOwner, engine) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !latestInPip) {
                val st = engine.state.value
                if (st.isPlaying) {
                    engine.setPaused(true)
                }
                viewModel.saveProgress(st.positionMs, st.durationMs)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // MediaSession + AudioFocus + приглушение громкости (ducking) + автопауза при отключении наушников.
    val mediaSessionController = remember(context, engine) {
        PlayerMediaSessionController(
            context = context,
            onPlay = { engine.setPaused(false) },
            onPause = { engine.setPaused(true) },
            onSeekTo = { pos -> engine.seekTo(pos) },
            onNext = {
                if (latestHasNext) {
                    viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
                    viewModel.playNextEpisode()
                }
            },
            onPrevious = {
                if (latestHasPrev) {
                    viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
                    viewModel.playPreviousEpisode()
                } else {
                    engine.seekTo(0L)
                }
            },
            onDuckChanged = { duck -> engine.setAudioDucking(duck) },
        )
    }

    LaunchedEffect(uiState.anime?.titleRu, uiState.currentEpisode?.number, playerState.durationMs) {
        val title = uiState.anime?.titleRu ?: "AniNya"
        val ep = uiState.currentEpisode?.number?.let { uiStrings.getString(TextRes.string.aninya_episode_386, it.episodeLabel()) } ?: ""
        mediaSessionController.updateMetadata(title, ep, playerState.durationMs)
    }

    // Запрашиваем/освобождаем AudioFocus только при смене состояния isPlaying (без спама каждую секунду).
    LaunchedEffect(playerState.isPlaying) {
        if (playerState.isPlaying) {
            mediaSessionController.requestAudioFocus()
        } else {
            mediaSessionController.abandonAudioFocus()
        }
    }

    LaunchedEffect(
        playerState.isPlaying,
        playerState.isBuffering,
        playerState.positionMs / 1000L,
        playerState.playbackSpeed,
        uiState.hasNextEpisode,
    ) {
        mediaSessionController.updatePlaybackState(
            isPlaying = playerState.isPlaying,
            isBuffering = playerState.isBuffering,
            positionMs = playerState.positionMs,
            speed = playerState.playbackSpeed,
            hasNext = uiState.hasNextEpisode,
        )
    }

    // Обновляем PiP-параметры и RemoteAction-кнопки (и autoEnter на Android 12+).
    LaunchedEffect(
        activity,
        playerState.videoWidth,
        playerState.videoHeight,
        playerState.isPlaying,
        uiState.hasNextEpisode,
    ) {
        PlayerPipHelper.updateParams(
            activity = activity,
            videoWidth = playerState.videoWidth,
            videoHeight = playerState.videoHeight,
            isPlaying = playerState.isPlaying,
            hasNextEpisode = uiState.hasNextEpisode,
            autoEnterEnabled = playerState.isPlaying,
        )
    }

    // Авто-вход в PiP по нажатию Home на Android 8–11 + приёмник кнопок PiP.
    DisposableEffect(context, activity) {
        val pipReceiver = PlayerPipHelper.registerActionReceiver(
            context = context,
            onTogglePlay = { engine.togglePlayPause() },
            onNextEpisode = {
                if (latestHasNext) {
                    viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
                    viewModel.playNextEpisode()
                }
            },
        )
        onRegisterUserLeaveHint {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && latestPlaying) {
                PlayerPipHelper.enterPip(
                    activity = activity,
                    videoWidth = latestVideoWidth,
                    videoHeight = latestVideoHeight,
                    isPlaying = true,
                    hasNextEpisode = latestHasNext,
                )
            }
        }
        onDispose {
            onRegisterUserLeaveHint(null)
            runCatching { context.unregisterReceiver(pipReceiver) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PlayerPipHelper.updateParams(
                    activity = activity,
                    videoWidth = 16,
                    videoHeight = 9,
                    isPlaying = false,
                    hasNextEpisode = false,
                    autoEnterEnabled = false,
                )
            }
        }
    }

    // Альбомная ориентация и полноэкранный immersive-режим на время просмотра.
    DisposableEffect(activity, engine) {
        viewModel.playbackFiles.attach()
        val window = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val prevBrightness = window?.attributes?.screenBrightness ?: -1f
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            cancelSubtitles()
            viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
            mediaSessionController.release()
            engine.release()
            viewModel.playbackFiles.detach()
            activity?.requestedOrientation = prevOrientation
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = prevBrightness
                window.attributes = lp
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}
