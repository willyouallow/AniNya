package com.aninya.feature.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.model.episodeLabel
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.SideEffect
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.player.AniNyaMpvSurface
import com.aninya.core.player.ExternalPlayerLauncher
import com.aninya.core.player.MpvPlayerEngine
import com.aninya.core.player.SyncPlayEvent
import com.aninya.core.player.SyncPlayEventType
import com.aninya.core.player.VideoAspectMode
import com.aninya.core.player.WatchTogetherClient
import com.aninya.core.player.WatchTogetherReaction
import com.aninya.data.skip.SkipSegment
import com.aninya.data.skip.SkipSegmentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val SPEED_PRESETS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

private enum class GestureAxis { NONE, BRIGHTNESS, VOLUME, SEEK }

private data class AutoSkipUndoState(val label: String, val restorePositionMs: Long)

@Composable
fun PlayerScreen(
    animeId: String,
    episodeNumber: Int,
    providerId: String = "aniliberty",
    voiceover: String? = null,
    initialRoomCode: String? = null,
    offlineQuality: String? = null,
    onBack: () -> Unit,
    isInPictureInPicture: Boolean = false,
    onRegisterUserLeaveHint: ((() -> Unit)?) -> Unit = {},
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val engine = remember(context) { MpvPlayerEngine(context) }
    val watchTogether = remember(viewModel.sharedOkHttpClient) {
        WatchTogetherClient(baseOkHttpClient = viewModel.sharedOkHttpClient)
    }
    val coroutineScope = rememberCoroutineScope()

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playerState by engine.state.collectAsStateWithLifecycle()
    val watchTogetherState by watchTogether.state.collectAsStateWithLifecycle()

    var controlsVisible by remember { mutableStateOf(true) }
    var remoteInteraction by remember { mutableIntStateOf(0) }
    val seekStepMs = uiState.seekStepSeconds * 1_000L
    var isLocked by remember { mutableStateOf(false) }
    var qualityMenuExpanded by remember { mutableStateOf(false) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var anime4kMenuExpanded by remember { mutableStateOf(false) }
    var overflowMenuExpanded by remember { mutableStateOf(false) }
    var tracksDialogVisible by remember { mutableStateOf(false) }
    var sleepDialogVisible by remember { mutableStateOf(false) }
    var screenshotDialogVisible by remember { mutableStateOf(false) }
    var episodesDialogVisible by remember { mutableStateOf(false) }
    var watchTogetherDialogVisible by remember { mutableStateOf(false) }
    var isSeeking by remember { mutableStateOf(false) }

    // Watch Together: летающие реакции и защита от эха
    var floatingReactions by remember { mutableStateOf<List<WatchTogetherReaction>>(emptyList()) }
    var suppressSyncUntilMs by remember { mutableLongStateOf(0L) }

    // Таймер сна
    var sleepTimerOption by remember { mutableStateOf(SleepTimerOption.OFF) }
    var sleepDeadlineMs by remember { mutableStateOf<Long?>(null) }
    var sleepRemainingSec by remember { mutableStateOf<Int?>(null) }

    // Плашка уведомления (скриншот / режим экрана / субтитры / таймер сна)
    var playerToastText by remember { mutableStateOf<String?>(null) }
    var lastScreenshotUri by remember { mutableStateOf<Uri?>(null) }

    // Применяем актуальный прокси в libmpv сразу после инициализации движка.
    LaunchedEffect(engine) {
        engine.setProxyConfig(viewModel.currentProxyConfig)
    }

    LaunchedEffect(initialRoomCode) {
        if (!initialRoomCode.isNullOrBlank()) watchTogetherDialogVisible = true
    }

    DisposableEffect(watchTogether) {
        onDispose { watchTogether.release() }
    }

    var pendingRoomState by remember(watchTogetherState.roomCode) { mutableStateOf<SyncPlayEvent?>(null) }
    var loadedEpisode by remember(engine) { mutableStateOf<Int?>(null) }

    // Приём удалённых событий синхронизации Watch Together
    LaunchedEffect(watchTogether, watchTogetherState.roomCode) {
        watchTogether.remoteEvents.collect { ev ->
            when (ev.type) {
                SyncPlayEventType.JOIN -> {
                    playerToastText = uiStrings.getString(TextRes.string.aninya_joined_the_room, ev.nickname)
                    lastScreenshotUri = null
                    // Отдаём новичку нашу текущую позицию
                    watchTogether.broadcastPlaybackState(
                        animeId = uiState.anime?.id ?: animeId,
                        episodeNumber = uiState.currentEpisode?.number ?: episodeNumber,
                        positionMs = engine.state.value.positionMs,
                        isPlaying = engine.state.value.isPlaying,
                        playbackSpeed = engine.state.value.playbackSpeed,
                    )
                }
                SyncPlayEventType.STATE -> {
                    val current = viewModel.uiState.value
                    val target = current.roomTarget(ev) ?: return@collect
                    val switching = target.number != current.currentEpisode?.number
                    if (switching && pendingRoomState?.episodeNumber != target.number) {
                        val before = engine.state.value
                        viewModel.saveProgress(before.positionMs, before.durationMs)
                        viewModel.playEpisode(target)
                    }
                    pendingRoomState = ev
                }
                else -> Unit
            }
        }
    }

    // Поток летающих эмодзи-реакций
    LaunchedEffect(watchTogether) {
        watchTogether.reactions.collect { r ->
            floatingReactions = (floatingReactions + r).takeLast(12)
            coroutineScope.launch {
                delay(2600L)
                floatingReactions = floatingReactions.filterNot { it.id == r.id }
            }
        }
    }

    fun broadcastSyncIfActive(
        isPlaying: Boolean = engine.state.value.isPlaying,
        posMs: Long = engine.state.value.positionMs,
        speed: Float = engine.state.value.playbackSpeed,
        epNum: Int = uiState.currentEpisode?.number ?: episodeNumber,
    ) {
        if (!watchTogetherState.isConnected) return
        if (System.currentTimeMillis() < suppressSyncUntilMs) return
        watchTogether.broadcastPlaybackState(
            animeId = uiState.anime?.id ?: animeId,
            episodeNumber = epNum,
            positionMs = posMs,
            isPlaying = isPlaying,
            playbackSpeed = speed,
        )
    }

    // Жесты и HUD-индикаторы
    var isBoost2x by remember { mutableStateOf(false) }
    var speedBeforeBoost by remember { mutableFloatStateOf(1.0f) }
    var brightnessHud by remember { mutableStateOf<Float?>(null) }
    var volumeHud by remember { mutableStateOf<Float?>(null) }
    var horizontalSeekTargetMs by remember { mutableStateOf<Long?>(null) }
    var horizontalSeekDeltaMs by remember { mutableLongStateOf(0L) }
    var doubleTapHud by remember { mutableStateOf<DoubleTapHud?>(null) }

    // Кнопка «−5 сек + временные субтитры»
    var tempSubBannerVisible by remember { mutableStateOf(false) }
    var tempSubJob by remember { mutableStateOf<Job?>(null) }

    // Автопропуск OP/ED (запоминаем пропущенные сегменты на серию, чтобы не зацикливаться)
    var autoSkippedKeys by remember(uiState.currentEpisode?.number) { mutableStateOf(emptySet<String>()) }
    var autoSkipUndo by remember(uiState.currentEpisode?.number) { mutableStateOf<AutoSkipUndoState?>(null) }

    // Выбор внешнего файла субтитров (.ass / .srt / .vtt)
    val externalSubLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val copied = withContext(Dispatchers.IO) { copyExternalSubtitleToCache(context, uri) }
                if (copied != null) {
                    engine.addExternalSubtitle(copied.first, copied.second)
                    playerToastText = uiStrings.getString(TextRes.string.aninya_added_subtitles, copied.second)
                    lastScreenshotUri = null
                } else {
                    playerToastText = uiStrings.getString(TextRes.string.aninya_could_not_read_subtitle_file)
                    lastScreenshotUri = null
                }
            }
        }
    }

    // Выбор внешнего файла озвучки (.mka / .m4a / .mp3 / .aac / .ogg)
    val externalAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val copied = withContext(Dispatchers.IO) { copyExternalAudioToCache(context, uri) }
                if (copied != null) {
                    engine.addExternalAudio(copied.first, copied.second)
                    playerToastText = uiStrings.getString(TextRes.string.aninya_added_audio, copied.second)
                    lastScreenshotUri = null
                } else {
                    playerToastText = uiStrings.getString(TextRes.string.aninya_could_not_read_audio_file)
                    lastScreenshotUri = null
                }
            }
        }
    }

    fun captureCleanFrame(includeSubtitles: Boolean) {
        coroutineScope.launch {
            val outDir = File(context.cacheDir, "screenshots").apply { mkdirs() }
            val outFile = File(outDir, "frame_${System.currentTimeMillis()}.png")
            val ok = withContext(Dispatchers.IO) {
                engine.captureScreenshot(outFile, includeSubtitles = includeSubtitles)
            }
            if (ok) {
                val shareUri = withContext(Dispatchers.IO) {
                    persistScreenshotToGalleryAndGetShareUri(
                        context = context,
                        cacheFile = outFile,
                        animeTitle = uiState.anime?.titleRu ?: "AniNya",
                        episodeNumber = uiState.currentEpisode?.number,
                    )
                }
                lastScreenshotUri = shareUri
                playerToastText = if (includeSubtitles) {
                    uiStrings.getString(TextRes.string.aninya_frame_with_subtitles_saved_to_pictures_aninya)
                } else {
                    uiStrings.getString(TextRes.string.aninya_frame_saved_to_pictures_aninya)
                }
            } else {
                lastScreenshotUri = null
                playerToastText = uiStrings.getString(TextRes.string.aninya_could_not_save_frame)
            }
        }
    }

    // Автоскрытие тоста
    LaunchedEffect(playerToastText) {
        if (playerToastText != null) {
            delay(4500L)
            playerToastText = null
            lastScreenshotUri = null
        }
    }

    LaunchedEffect(sleepDeadlineMs) {
        val deadline = sleepDeadlineMs
        if (deadline != null) {
            countDownTo(deadline, android.os.SystemClock::elapsedRealtime) { sleepRemainingSec = it }
            sleepDeadlineMs = null
            engine.setPaused(true)
            viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
            sleepTimerOption = SleepTimerOption.OFF
            sleepRemainingSec = null
            lastScreenshotUri = null
            playerToastText = uiStrings.getString(TextRes.string.aninya_sleep_timer_paused_playback)
        } else {
            sleepRemainingSec = null
        }
    }

    LaunchedEffect(animeId, episodeNumber, providerId, voiceover, offlineQuality) {
        viewModel.load(animeId, episodeNumber, providerId, voiceover, offlineQuality)
    }

    // Синхронизируем сохранённый пресет Anime4K с движком libmpv.
    LaunchedEffect(uiState.preferredAnime4kPreset) {
        if (playerState.anime4kPreset != uiState.preferredAnime4kPreset) {
            engine.setAnime4kPreset(uiState.preferredAnime4kPreset)
        }
    }

    // Как только известна длительность серии — дообогащаем AniSkip таймкодами (если нужно).
    LaunchedEffect(uiState.currentEpisode?.number, playerState.durationMs) {
        if (playerState.durationMs > 0L) {
            viewModel.refreshSkipTimesWithDuration(playerState.durationMs)
        }
    }

    PlayerSystemEffects(
        activity, engine, viewModel, uiState, playerState, isInPictureInPicture, onRegisterUserLeaveHint,
        cancelTemporarySubtitles = { tempSubJob?.cancel() },
    )

    // Загружаем HLS-поток в libmpv при смене серии или качества.
    LaunchedEffect(engine, uiState.anime?.id, uiState.currentEpisode?.number, uiState.activeStream) {
        val stream = uiState.activeStream ?: return@LaunchedEffect
        val episode = uiState.currentEpisode?.number ?: return@LaunchedEffect
        val file = PlaybackFile(uiState.anime?.id ?: return@LaunchedEffect, episode, stream)
        loadedEpisode = null
        val remote = pendingRoomState?.takeIf { it.episodeNumber == episode }
        engine.loadStream(stream, startPositionMs = remote?.positionMs ?: uiState.resumePositionMs)
        // The previous local playlist can still be in use until libmpv opens the new file.
        engine.state.first { it.isReady }
        viewModel.playbackFiles.ready(file)
        loadedEpisode = episode
    }

    // Never seek the previous file while the next episode is still resolving.
    LaunchedEffect(pendingRoomState, loadedEpisode, uiState.error, uiState.activeStream?.url) {
        val ev = pendingRoomState ?: return@LaunchedEffect
        if (uiState.error != null) {
            pendingRoomState = null
            return@LaunchedEffect
        }
        if (loadedEpisode != ev.episodeNumber || uiState.currentEpisode?.number != loadedEpisode) {
            return@LaunchedEffect
        }
        val playback = engine.state.first { it.isReady || it.error != null }
        pendingRoomState = null
        if (!playback.isReady || viewModel.uiState.value.currentEpisode?.number != ev.episodeNumber) {
            return@LaunchedEffect
        }
        suppressSyncUntilMs = System.currentTimeMillis() + 1200L
        if (WatchTogetherClient.shouldCorrectDrift(playback.positionMs, ev.positionMs)) {
            engine.seekTo(ev.positionMs)
        }
        if (playback.isPlaying != ev.isPlaying) engine.setPaused(!ev.isPlaying)
        if (abs(playback.playbackSpeed - ev.playbackSpeed) > 0.05f) engine.setSpeed(ev.playbackSpeed)
        playerToastText = "👥 ${ev.nickname}: ${if (ev.isPlaying) "▶" else "⏸"} ${formatTime(ev.positionMs)}"
        lastScreenshotUri = null
    }

    // Периодически сохраняем прогресс просмотра в Room каждые 5 секунд + при завершении серии.
    LaunchedEffect(uiState.currentEpisode?.number, playerState.isPlaying) {
        while (playerState.isPlaying) {
            delay(5_000L)
            viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
        }
    }
    LaunchedEffect(playerState.isEnded) {
        if (!playerState.isEnded || !playerState.isReady) return@LaunchedEffect
        val current = viewModel.uiState.value
        val file = PlaybackFile(
            current.anime?.id ?: return@LaunchedEffect,
            current.currentEpisode?.number ?: return@LaunchedEffect,
            current.activeStream ?: return@LaunchedEffect,
        )
        if (!viewModel.playbackFiles.isPlaying(file)) return@LaunchedEffect
        controlsVisible = true
        viewModel.saveProgress(playerState.durationMs, playerState.durationMs)
        val stopAfterEpisode = sleepTimerOption == SleepTimerOption.END_OF_EPISODE ||
            sleepDeadlineMs?.let { it <= android.os.SystemClock.elapsedRealtime() } == true
        when (current.endAction(stopAfterEpisode, watchTogetherState.isConnected)) {
            EpisodeEndAction.STOP_TIMER -> {
                engine.setPaused(true)
                sleepDeadlineMs = null
                sleepTimerOption = SleepTimerOption.OFF
                lastScreenshotUri = null
                playerToastText = uiStrings.getString(TextRes.string.aninya_episode_finished_sleep_timer_stopped_playback)
            }
            EpisodeEndAction.PLAY_NEXT -> viewModel.playNextEpisode()
            EpisodeEndAction.STAY -> Unit
        }
    }

    // Keep controls visible during remote navigation.
    LaunchedEffect(
        controlsVisible,
        remoteInteraction,
        uiState.controlsTimeoutSeconds,
        playerState.isPlaying,
        isSeeking,
        qualityMenuExpanded,
        speedMenuExpanded,
        anime4kMenuExpanded,
        overflowMenuExpanded,
        tracksDialogVisible,
    ) {
        if (
            controlsVisible &&
            playerState.isPlaying &&
            !isSeeking &&
            !qualityMenuExpanded &&
            !speedMenuExpanded &&
            !anime4kMenuExpanded &&
            !overflowMenuExpanded &&
            !tracksDialogVisible
        ) {
            delay(uiState.controlsTimeoutSeconds * 1_000L)
            controlsVisible = false
        }
    }

    // Автоскрытие плашек double-tap, отмены автопропуска и предупреждения GPU-фоллбэка.
    LaunchedEffect(doubleTapHud) {
        if (doubleTapHud != null) {
            delay(650L)
            doubleTapHud = null
        }
    }
    LaunchedEffect(autoSkipUndo) {
        if (autoSkipUndo != null) {
            delay(5_000L)
            autoSkipUndo = null
        }
    }
    LaunchedEffect(playerState.shaderFallbackMessage) {
        if (playerState.shaderFallbackMessage != null) {
            delay(5_000L)
            engine.clearShaderFallbackMessage()
        }
    }

    // Определяем активный сегмент OP/ED/Recap и применяем автопропуск при включённой настройке.
    val currentPosSec = playerState.positionMs / 1000.0
    val activeSkipSegment: SkipSegment? = uiState.skipTimes.activeSegmentAt(currentPosSec)

    LaunchedEffect(
        activeSkipSegment?.type,
        activeSkipSegment?.startSec,
        uiState.autoSkipOpening,
        uiState.autoSkipEnding,
        playerState.isPlaying,
    ) {
        val seg = activeSkipSegment ?: return@LaunchedEffect
        if (!playerState.isPlaying) return@LaunchedEffect
        val shouldAutoSkip = when (seg.type) {
            SkipSegmentType.OPENING -> uiState.autoSkipOpening
            SkipSegmentType.ENDING -> uiState.autoSkipEnding
            SkipSegmentType.RECAP -> false
        }
        val key = "${seg.type}:${seg.startSec.toInt()}"
        if (shouldAutoSkip && key !in autoSkippedKeys) {
            val restoreMs = playerState.positionMs
            val targetMs = (seg.endSec * 1000.0).toLong()
            autoSkippedKeys = autoSkippedKeys + key
            engine.seekTo(targetMs)
            broadcastSyncIfActive(posMs = targetMs)
            autoSkipUndo = AutoSkipUndoState(uiStrings.getString(TextRes.string.aninya_skipped_778, seg.type.labelRu), restoreMs)
        }
    }

    // Кнопка «−5 сек + временные субтитры на 8 сек» (возвращает исходный sid, только если пользователь не менял субтитры вручную)
    fun triggerReplay5WithSubtitles() {
        val targetPos = (engine.state.value.positionMs - 5_000L).coerceAtLeast(0L)
        engine.seekBy(-5_000L)
        broadcastSyncIfActive(posMs = targetPos)
        val subs = engine.state.value.subtitleTracks
        val previousSid = engine.state.value.selectedSubtitleId
        if (subs.isNotEmpty() && previousSid == null) {
            val preferredSub = subs.firstOrNull { track ->
                val lang = track.lang?.lowercase().orEmpty()
                val title = track.title?.lowercase().orEmpty()
                lang.startsWith("ru") || title.contains("рус") || title.contains("rus")
            } ?: subs.first()
            val tempSubId = preferredSub.id
            engine.selectSubtitleTrack(tempSubId)
            tempSubBannerVisible = true
            tempSubJob?.cancel()
            tempSubJob = coroutineScope.launch {
                delay(8_000L)
                if (engine.state.value.selectedSubtitleId == tempSubId) {
                    engine.selectSubtitleTrack(previousSid)
                }
                tempSubBannerVisible = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .playerRemoteControls(
                visible = controlsVisible,
                locked = isLocked,
                enabled = !isInPictureInPicture,
                onInteraction = {
                    remoteInteraction++
                    controlsVisible = true
                },
                onTogglePlay = {
                    val playing = !engine.state.value.isPlaying
                    engine.setPaused(!playing)
                    broadcastSyncIfActive(isPlaying = playing)
                },
                onSeek = { direction ->
                    val current = engine.state.value
                    val target = (current.positionMs + direction * seekStepMs)
                        .coerceIn(0L, current.durationMs.coerceAtLeast(0L))
                    engine.seekTo(target)
                    broadcastSyncIfActive(posMs = target)
                },
                onSkip = { direction ->
                    viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                    if (direction > 0) viewModel.playNextEpisode() else viewModel.playPreviousEpisode()
                },
            ),
    ) {
        AniNyaMpvSurface(
            engine = engine,
            modifier = Modifier.fillMaxSize(),
        )

        // Слой жестов (отключается в PiP-режиме; при блокировке оставляет только тап для показа замка).
        if (!isInPictureInPicture) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isLocked, seekStepMs) {
                        detectTapGestures(
                            onTap = { controlsVisible = !controlsVisible },
                            onDoubleTap = { offset ->
                                if (isLocked) return@detectTapGestures
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val curPos = engine.state.value.positionMs
                                val dur = engine.state.value.durationMs.coerceAtLeast(1L)
                                when {
                                    offset.x < w * 0.35f -> {
                                        val nextPos = (curPos - seekStepMs).coerceAtLeast(0L)
                                        engine.seekBy(-seekStepMs)
                                        broadcastSyncIfActive(posMs = nextPos)
                                        doubleTapHud = DoubleTapHud(uiStrings.getString(TextRes.string.aninya_s_780, uiState.seekStepSeconds), isLeft = true)
                                    }
                                    offset.x > w * 0.65f -> {
                                        val nextPos = (curPos + seekStepMs).coerceAtMost(dur)
                                        engine.seekBy(seekStepMs)
                                        broadcastSyncIfActive(posMs = nextPos)
                                        doubleTapHud = DoubleTapHud(uiStrings.getString(TextRes.string.aninya_s_781, uiState.seekStepSeconds), isLeft = false)
                                    }
                                    else -> {
                                        val nextPlaying = !engine.state.value.isPlaying
                                        engine.togglePlayPause()
                                        broadcastSyncIfActive(isPlaying = nextPlaying, posMs = curPos)
                                    }
                                }
                            },
                            onPress = {
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    if (isBoost2x) {
                                        isBoost2x = false
                                        engine.setSpeed(speedBeforeBoost)
                                    }
                                }
                            },
                            onLongPress = {
                                if (!isLocked) {
                                    speedBeforeBoost = engine.state.value.playbackSpeed
                                    isBoost2x = true
                                    engine.setSpeed(2.0f)
                                }
                            },
                        )
                    }
                    .pointerInput(isLocked, activity) {
                        if (isLocked) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var axis = GestureAxis.NONE
                            var totalDx = 0f
                            var totalDy = 0f
                            val slop = viewConfiguration.touchSlop
                            val viewWidth = size.width.toFloat().coerceAtLeast(1f)
                            val viewHeight = size.height.toFloat().coerceAtLeast(1f)

                            var startBrightness = currentWindowBrightness(activity, context)
                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            var currentVolFraction = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol
                            val startSeekPosMs = engine.state.value.positionMs
                            val totalDurationMs = engine.state.value.durationMs

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (axis == GestureAxis.SEEK && horizontalSeekTargetMs != null) {
                                        val targetMs = horizontalSeekTargetMs!!
                                        engine.seekTo(targetMs)
                                        broadcastSyncIfActive(posMs = targetMs)
                                    }
                                    brightnessHud = null
                                    volumeHud = null
                                    horizontalSeekTargetMs = null
                                    break
                                }
                                if (isBoost2x) continue

                                val delta = change.position - change.previousPosition
                                totalDx += delta.x
                                totalDy += delta.y

                                if (axis == GestureAxis.NONE) {
                                    if (abs(totalDx) > slop && abs(totalDx) > abs(totalDy) * 1.25f) {
                                        if (totalDurationMs > 0L) {
                                            axis = GestureAxis.SEEK
                                        }
                                    } else if (abs(totalDy) > slop && abs(totalDy) > abs(totalDx) * 1.25f) {
                                        axis = if (down.position.x < viewWidth * 0.5f) {
                                            GestureAxis.BRIGHTNESS
                                        } else {
                                            GestureAxis.VOLUME
                                        }
                                    }
                                }

                                when (axis) {
                                    GestureAxis.BRIGHTNESS -> {
                                        change.consume()
                                        startBrightness = (startBrightness - delta.y / (viewHeight * 0.65f)).coerceIn(0.02f, 1f)
                                        activity?.window?.let { win ->
                                            val lp = win.attributes
                                            lp.screenBrightness = startBrightness
                                            win.attributes = lp
                                        }
                                        brightnessHud = startBrightness
                                    }
                                    GestureAxis.VOLUME -> {
                                        change.consume()
                                        currentVolFraction = (currentVolFraction - delta.y / (viewHeight * 0.65f)).coerceIn(0f, 1f)
                                        val targetVol = (currentVolFraction * maxVol).roundToInt().coerceIn(0, maxVol)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                        volumeHud = currentVolFraction
                                    }
                                    GestureAxis.SEEK -> {
                                        change.consume()
                                        val deltaMs = ((totalDx / viewWidth) * 90_000f).toLong()
                                        val targetMs = (startSeekPosMs + deltaMs).coerceIn(0L, totalDurationMs)
                                        horizontalSeekDeltaMs = targetMs - startSeekPosMs
                                        horizontalSeekTargetMs = targetMs
                                    }
                                    GestureAxis.NONE -> Unit
                                }
                            }
                        }
                    },
            )
        }

        // Индикатор буферизации
        if (uiState.isLoading || playerState.isBuffering) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // В PiP-режиме показываем чистое видео без оверлеев.
        if (isInPictureInPicture) return@Box

        PlayerIndicators(
            isBoost2x, brightnessHud, volumeHud, horizontalSeekTargetMs, horizontalSeekDeltaMs,
            doubleTapHud, playerState.durationMs, playerState.shaderFallbackMessage,
            tempSubBannerVisible, controlsVisible,
        )

        // Ошибка загрузки/плеера с кнопкой «Повторить»
        val err = uiState.error ?: playerState.error
        if (err != null) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xDD09090D),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(err, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                if (uiState.error != null || uiState.activeStream == null) {
                                    viewModel.retryLoad()
                                } else {
                                    uiState.activeStream?.let { stream ->
                                        engine.loadStream(stream, startPositionMs = playerState.positionMs)
                                    }
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(uiStrings.getString(TextRes.string.aninya_retry))
                        }
                        OutlinedButton(onClick = onBack, shape = RoundedCornerShape(999.dp)) {
                            Text(uiStrings.getString(TextRes.string.aninya_back), color = Color.White)
                        }
                    }
                }
            }
        }

        // Плавающая кнопка пропуска OP/ED/Recap (AniLiberty + AniSkip)
        AnimatedVisibility(
            visible = activeSkipSegment != null && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .displayCutoutPadding()
                .padding(end = 20.dp, bottom = if (controlsVisible) 96.dp else 28.dp),
        ) {
            activeSkipSegment?.let { seg ->
                val accentTint = when (seg.type) {
                    SkipSegmentType.OPENING -> AniNyaTokens.OpeningAmber
                    SkipSegmentType.ENDING -> Color(0xFF7DD3FC)
                    SkipSegmentType.RECAP -> Color(0xFFFDE047)
                }
                Surface(
                    onClick = {
                        val targetMs = (seg.endSec * 1000.0).toLong()
                        engine.seekTo(targetMs)
                        broadcastSyncIfActive(posMs = targetMs)
                    },
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xD91A1A26),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = null,
                            tint = accentTint,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "${seg.type.skipActionRu} • ${seg.source.displayName}",
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }

        // Плашка отмены автопропуска OP/ED (со смещением вверх, если активен LiveChat)
        val hasLiveChat = watchTogetherState.isConnected && watchTogetherState.messages.isNotEmpty()
        AnimatedVisibility(
            visible = autoSkipUndo != null && activeSkipSegment == null && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .displayCutoutPadding()
                .padding(
                    start = 20.dp,
                    bottom = when {
                        hasLiveChat -> 196.dp
                        controlsVisible -> 96.dp
                        else -> 28.dp
                    },
                ),
        ) {
            autoSkipUndo?.let { undo ->
                Surface(
                    onClick = {
                        engine.seekTo(undo.restorePositionMs)
                        broadcastSyncIfActive(posMs = undo.restorePositionMs)
                        autoSkipUndo = null
                    },
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xD91A1A26),
                ) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_undo_784, undo.label),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }

        // Основной стеклянный оверлей контролов
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (isLocked) {
                Box(modifier = Modifier.fillMaxSize().displayCutoutPadding()) {
                    Surface(
                        onClick = { isLocked = false },
                        shape = CircleShape,
                        color = Color(0xB309090D),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(20.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = uiStrings.getString(TextRes.string.aninya_unlock),
                            tint = Color.White,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Верхняя стеклянная панель (с учётом выреза камеры и компактным меню «Ещё»)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(listOf(Color(0xD909090D), Color.Transparent)),
                            )
                            .displayCutoutPadding()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            IconButton(
                                onClick = {
                                    viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                                    onBack()
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = uiStrings.getString(TextRes.string.aninya_back), tint = Color.White)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = buildString {
                                        append(uiState.anime?.titleRu ?: "AniNya")
                                        uiState.currentEpisode?.let { append(uiStrings.getString(TextRes.string.aninya_episode_786, it.number.episodeLabel())) }
                                    },
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                uiState.activeStream?.voiceover?.let { studio ->
                                    Text(
                                        text = studio,
                                        color = Color(0xB3FFFFFF),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            // Активный статус-бейдж комнаты или таймера сна (виден, только когда включён)
                            if (watchTogetherState.roomCode != null) {
                                GlassBadge(
                                    text = "👥 ${watchTogetherState.peerCount}",
                                    accent = true,
                                    onClick = { watchTogetherDialogVisible = true },
                                )
                            }
                            if (sleepTimerOption != SleepTimerOption.OFF) {
                                val sleepBadge = when {
                                    sleepTimerOption == SleepTimerOption.END_OF_EPISODE -> uiStrings.getString(TextRes.string.aninya_episode_787)
                                    sleepRemainingSec != null -> {
                                        val sec = sleepRemainingSec ?: 0
                                        "🌙 %d:%02d".format(sec / 60, sec % 60)
                                    }
                                    else -> "🌙"
                                }
                                GlassBadge(
                                    text = sleepBadge,
                                    accent = true,
                                    onClick = { sleepDialogVisible = true },
                                )
                            }

                            // Переключатель Anime4K v4 на лету
                            Box {
                                GlassBadge(
                                    text = playerState.anime4kPreset.badge,
                                    accent = playerState.anime4kPreset != Anime4kPreset.OFF,
                                    onClick = { anime4kMenuExpanded = true },
                                )
                                DropdownMenu(
                                    expanded = anime4kMenuExpanded,
                                    onDismissRequest = { anime4kMenuExpanded = false },
                                ) {
                                    Anime4kPreset.entries.forEach { preset ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = if (preset == playerState.anime4kPreset) "✓ ${preset.displayName}" else preset.displayName,
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                            },
                                            onClick = {
                                                anime4kMenuExpanded = false
                                                engine.setAnime4kPreset(preset)
                                                viewModel.selectAnime4kPreset(preset)
                                            },
                                        )
                                    }
                                }
                            }

                            // Выбор качества
                            Box {
                                GlassBadge(
                                    text = uiState.activeStream?.quality ?: uiStrings.getString(TextRes.string.quality_auto),
                                    onClick = { qualityMenuExpanded = true },
                                )
                                DropdownMenu(
                                    expanded = qualityMenuExpanded,
                                    onDismissRequest = { qualityMenuExpanded = false },
                                ) {
                                    uiState.availableStreams.forEach { stream ->
                                        DropdownMenuItem(
                                            text = { Text(stream.quality) },
                                            onClick = {
                                                qualityMenuExpanded = false
                                                viewModel.selectQuality(stream, playerState.positionMs)
                                            },
                                        )
                                    }
                                }
                            }

                            // Дорожки / Субтитры / Масштаб / Автопропуск
                            IconButton(
                                onClick = {
                                    engine.refreshTracks()
                                    tracksDialogVisible = true
                                },
                            ) {
                                Icon(Icons.Rounded.Tune, contentDescription = uiStrings.getString(TextRes.string.aninya_tracks_and_subtitles), tint = Color.White)
                            }

                            // Блокировка экрана
                            IconButton(onClick = { isLocked = true }) {
                                Icon(Icons.Rounded.LockOpen, contentDescription = uiStrings.getString(TextRes.string.aninya_lock), tint = Color.White)
                            }

                            // Компактное меню дополнительных инструментов (не переполняет верхнюю панель)
                            Box {
                                IconButton(onClick = { overflowMenuExpanded = true }) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = uiStrings.getString(TextRes.string.aninya_more), tint = Color.White)
                                }
                                DropdownMenu(
                                    expanded = overflowMenuExpanded,
                                    onDismissRequest = { overflowMenuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(uiStrings.getString(TextRes.string.aninya_watch_together)) },
                                        leadingIcon = { Icon(Icons.Rounded.Groups, contentDescription = null) },
                                        onClick = {
                                            overflowMenuExpanded = false
                                            watchTogetherDialogVisible = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(uiStrings.getString(TextRes.string.aninya_capture_frame)) },
                                        leadingIcon = { Icon(Icons.Rounded.CameraAlt, contentDescription = null) },
                                        onClick = {
                                            overflowMenuExpanded = false
                                            screenshotDialogVisible = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(uiStrings.getString(TextRes.string.aninya_sleep_timer)) },
                                        leadingIcon = { Icon(Icons.Rounded.Bedtime, contentDescription = null) },
                                        onClick = {
                                            overflowMenuExpanded = false
                                            sleepDialogVisible = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(uiStrings.getString(TextRes.string.aninya_external_player)) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null) },
                                        onClick = {
                                            overflowMenuExpanded = false
                                            val stream = uiState.activeStream ?: return@DropdownMenuItem
                                            engine.setPaused(true)
                                            viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                                            val title = buildString {
                                                append(uiState.anime?.titleRu ?: "AniNya")
                                                uiState.currentEpisode?.let { append(uiStrings.getString(TextRes.string.aninya_episode_793, it.number.episodeLabel())) }
                                            }
                                            ExternalPlayerLauncher.openStream(
                                                context = context,
                                                stream = stream,
                                                title = title,
                                                positionMs = playerState.positionMs,
                                            )
                                        },
                                    )
                                    if (PlayerPipHelper.isSupported(activity)) {
                                        DropdownMenuItem(
                                            text = { Text(uiStrings.getString(TextRes.string.aninya_picture_in_picture)) },
                                            leadingIcon = { Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = null) },
                                            onClick = {
                                                overflowMenuExpanded = false
                                                PlayerPipHelper.enterPip(
                                                    activity = activity,
                                                    videoWidth = playerState.videoWidth,
                                                    videoHeight = playerState.videoHeight,
                                                    isPlaying = playerState.isPlaying,
                                                    hasNextEpisode = uiState.hasNextEpisode,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Центральные кнопки: «−5с + сабы», Play/Pause, «+10с»
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(26.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            onClick = { triggerReplay5WithSubtitles() },
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0x9909090D),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Replay5,
                                    contentDescription = uiStrings.getString(TextRes.string.aninya_replay_5_seconds_with_subtitles),
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp),
                                )
                                if (playerState.subtitleTracks.isNotEmpty()) {
                                    Icon(
                                        imageVector = Icons.Rounded.Subtitles,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = {
                                val nextPlaying = !playerState.isPlaying
                                engine.togglePlayPause()
                                viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                                broadcastSyncIfActive(isPlaying = nextPlaying, posMs = playerState.positionMs)
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                        ) {
                            Icon(
                                imageVector = if (playerState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (playerState.isPlaying) uiStrings.getString(TextRes.string.aninya_pause) else uiStrings.getString(TextRes.string.aninya_play_796),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier
                                    .padding(16.dp)
                                    .size(34.dp),
                            )
                        }
                        Surface(
                            onClick = {
                                val nextPos = (playerState.positionMs + seekStepMs).coerceAtMost(playerState.durationMs.coerceAtLeast(1L))
                                engine.seekBy(seekStepMs)
                                broadcastSyncIfActive(posMs = nextPos)
                            },
                            shape = CircleShape,
                            color = Color(0x9909090D),
                        ) {
                            Icon(
                                imageVector = if (uiState.seekStepSeconds == 10) Icons.Rounded.Forward10 else Icons.Rounded.FastForward,
                                contentDescription = uiStrings.getString(TextRes.string.aninya_s_781, uiState.seekStepSeconds),
                                tint = Color.White,
                                modifier = Modifier
                                    .padding(12.dp)
                                    .size(28.dp),
                            )
                        }
                    }

                    // Быстрая полоска реакций поверх плеера (поднимается выше, если видна кнопка пропуска OP/ED)
                    if (watchTogetherState.isConnected) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .displayCutoutPadding()
                                .padding(
                                    end = 20.dp,
                                    bottom = if (activeSkipSegment != null) 152.dp else 104.dp,
                                ),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            QUICK_REACTIONS.forEach { emoji ->
                                Surface(
                                    onClick = { watchTogether.sendReaction(emoji) },
                                    shape = CircleShape,
                                    color = Color(0x9909090D),
                                ) {
                                    Text(
                                        text = emoji,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Нижняя панель таймлайна с зонами OP/ED/Recap (рисуем маркеры ПОД бегунком Slider)
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(listOf(Color.Transparent, Color(0xE609090D))),
                            )
                            .displayCutoutPadding()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        val durationMs = playerState.durationMs.coerceAtLeast(1L)
                        val playbackFraction = (playerState.positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                        val timeline = rememberSliderState(playbackFraction)
                        SideEffect { if (!isSeeking) timeline.value = playbackFraction }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(34.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            // Цветные маркеры глав OP / ED / Recap под ползунком перемотки
                            if (uiState.skipTimes.segments.isNotEmpty() && playerState.durationMs > 0L) {
                                val totalSec = (playerState.durationMs / 1000f).coerceAtLeast(1f)
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .padding(horizontal = 10.dp),
                                ) {
                                    uiState.skipTimes.segments.forEach { seg ->
                                        val startFrac = (seg.startSec.toFloat() / totalSec).coerceIn(0f, 1f)
                                        val endFrac = (seg.endSec.toFloat() / totalSec).coerceIn(startFrac, 1f)
                                        val segColor = when (seg.type) {
                                            SkipSegmentType.OPENING -> AniNyaTokens.OpeningAmber
                                            SkipSegmentType.ENDING -> Color(0xFF7DD3FC)
                                            SkipSegmentType.RECAP -> Color(0xFFFDE047)
                                        }
                                        drawRoundRect(
                                            color = segColor.copy(alpha = 0.92f),
                                            topLeft = Offset(size.width * startFrac, 0f),
                                            size = Size((size.width * (endFrac - startFrac)).coerceAtLeast(6f), size.height),
                                            cornerRadius = CornerRadius(4f, 4f),
                                        )
                                    }
                                }
                            }
                            Slider(
                                state = timeline,
                                onValueChange = { frac ->
                                    isSeeking = true
                                    timeline.value = frac
                                },
                                onValueChangeFinished = {
                                    isSeeking = false
                                    val targetMs = (timeline.value * durationMs).toLong()
                                    engine.seekTo(targetMs)
                                    broadcastSyncIfActive(posMs = targetMs)
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = Color(0x55FFFFFF),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${formatTime(playerState.positionMs)} / ${formatTime(playerState.durationMs)}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge,
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                // Циклическое переключение масштаба Fit / Fill / Stretch / 16:9
                                GlassBadge(
                                    text = playerState.aspectMode.shortBadge,
                                    accent = playerState.aspectMode != VideoAspectMode.FIT,
                                    onClick = {
                                        val all = VideoAspectMode.entries
                                        val next = all[(playerState.aspectMode.ordinal + 1) % all.size]
                                        engine.setAspectMode(next)
                                        lastScreenshotUri = null
                                        playerToastText = uiStrings.getString(TextRes.string.aninya_scale, next.label)
                                    },
                                )

                                Box {
                                    GlassBadge(
                                        text = String.format(Locale.US, "%.2gx", playerState.playbackSpeed),
                                        accent = abs(playerState.playbackSpeed - 1.0f) > 0.02f,
                                        onClick = { speedMenuExpanded = true },
                                    )
                                    DropdownMenu(
                                        expanded = speedMenuExpanded,
                                        onDismissRequest = { speedMenuExpanded = false },
                                    ) {
                                        SPEED_PRESETS.forEach { spd ->
                                            DropdownMenuItem(
                                                text = { Text("${spd}x") },
                                                onClick = {
                                                    speedMenuExpanded = false
                                                    engine.setSpeed(spd)
                                                    broadcastSyncIfActive(speed = spd)
                                                },
                                            )
                                        }
                                    }
                                }

                                if (uiState.episodes.size > 1) {
                                    GlassBadge(
                                        text = uiStrings.getString(TextRes.string.aninya_episodes_460),
                                        onClick = { episodesDialogVisible = true },
                                    )
                                }

                                if (uiState.hasNextEpisode) {
                                    GlassBadge(
                                        text = uiStrings.getString(TextRes.string.aninya_next_episode_798),
                                        accent = true,
                                        onClick = {
                                            viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                                            val curNum = uiState.currentEpisode?.number ?: episodeNumber
                                            val nextEp = uiState.adjacent(curNum, forward = true)
                                            viewModel.playNextEpisode()
                                            nextEp?.let {
                                                broadcastSyncIfActive(posMs = 0L, epNum = it.number)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Летающие реакции и живой чат Watch Together (видны даже при скрытых контролах!)
        if (!isInPictureInPicture && floatingReactions.isNotEmpty()) {
            FloatingReactionsOverlay(reactions = floatingReactions)
        }
        if (!isInPictureInPicture && watchTogetherState.isConnected && watchTogetherState.messages.isNotEmpty()) {
            LiveChatOverlay(
                messages = watchTogetherState.messages,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .displayCutoutPadding(),
            )
        }

        // Плашка уведомления (скриншот + кнопка «Поделиться», масштаб, таймер сна, внешние сабы)
        AnimatedVisibility(
            visible = playerToastText != null && !isInPictureInPicture,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 64.dp),
        ) {
            playerToastText?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xDD12121A),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = msg,
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        lastScreenshotUri?.let { uri ->
                            Surface(
                                onClick = {
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(share, uiStrings.getString(TextRes.string.aninya_share_frame)))
                                },
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primary,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Share,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = uiStrings.getString(TextRes.string.aninya_share),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Модальное окно дорожек, субтитров, масштаба и автопропуска
        if (tracksDialogVisible) {
            PlayerTracksDialog(
                playerState = playerState,
                autoSkipOpening = uiState.autoSkipOpening,
                autoSkipEnding = uiState.autoSkipEnding,
                onSelectAudio = { engine.selectAudioTrack(it) },
                onPickExternalAudio = {
                    tracksDialogVisible = false
                    externalAudioLauncher.launch(arrayOf("audio/*", "*/*"))
                },
                onSelectSubtitle = { engine.selectSubtitleTrack(it) },
                onPickExternalSubtitle = {
                    tracksDialogVisible = false
                    externalSubLauncher.launch(arrayOf("*/*"))
                },
                onSetSubtitleScale = { engine.setSubtitleScale(it) },
                onAdjustSubtitleDelay = { delta -> engine.setSubtitleDelay(playerState.subtitleDelaySec + delta) },
                onResetSubtitleDelay = { engine.setSubtitleDelay(0.0) },
                onSelectAspectMode = { mode ->
                    engine.setAspectMode(mode)
                    lastScreenshotUri = null
                    playerToastText = uiStrings.getString(TextRes.string.aninya_scale, mode.label)
                },
                onToggleAutoSkipOpening = viewModel::toggleAutoSkipOpening,
                onToggleAutoSkipEnding = viewModel::toggleAutoSkipEnding,
                onDismiss = { tracksDialogVisible = false },
            )
        }

        if (sleepDialogVisible) {
            SleepTimerDialog(
                selected = sleepTimerOption,
                remainingSec = sleepRemainingSec,
                onSelect = { opt ->
                    sleepTimerOption = opt
                    sleepDeadlineMs = opt.minutes?.let { android.os.SystemClock.elapsedRealtime() + it * 60_000L }
                    lastScreenshotUri = null
                    playerToastText = if (opt == SleepTimerOption.OFF) {
                        uiStrings.getString(TextRes.string.aninya_sleep_timer_off)
                    } else {
                        uiStrings.getString(TextRes.string.aninya_sleep_timer_801, opt.label)
                    }
                },
                onDismiss = { sleepDialogVisible = false },
            )
        }

        if (screenshotDialogVisible) {
            ScreenshotCaptureDialog(
                onCaptureClean = { captureCleanFrame(includeSubtitles = false) },
                onCaptureWithSubtitles = { captureCleanFrame(includeSubtitles = true) },
                onDismiss = { screenshotDialogVisible = false },
            )
        }

        if (episodesDialogVisible) {
            PlayerEpisodesDialog(
                episodes = uiState.episodes,
                currentEpisodeNumber = uiState.currentEpisode?.number,
                onSelectEpisode = { ep ->
                    viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                    viewModel.playEpisode(ep)
                    broadcastSyncIfActive(posMs = 0L, epNum = ep.number)
                },
                onDismiss = { episodesDialogVisible = false },
            )
        }

        if (watchTogetherDialogVisible) {
            WatchTogetherDialog(
                context = context,
                state = watchTogetherState,
                initialCode = initialRoomCode,
                animeId = uiState.anime?.id ?: animeId,
                animeTitle = uiState.anime?.titleRu,
                episodeNumber = uiState.currentEpisode?.number ?: episodeNumber,
                providerId = uiState.providerId,
                voiceover = uiState.activeStream?.voiceover ?: uiState.voiceover,
                onCreateRoom = { nick ->
                    val code = WatchTogetherClient.generateRoomCode()
                    watchTogether.joinRoom(
                        rawCode = code,
                        nickname = nick,
                        animeId = uiState.anime?.id ?: animeId,
                        episodeNumber = uiState.currentEpisode?.number ?: episodeNumber,
                    )
                },
                onJoinRoom = { code, nick ->
                    watchTogether.joinRoom(
                        rawCode = code,
                        nickname = nick,
                        animeId = uiState.anime?.id ?: animeId,
                        episodeNumber = uiState.currentEpisode?.number ?: episodeNumber,
                    )
                },
                onLeaveRoom = { watchTogether.leaveRoom() },
                onForceSyncNow = {
                    watchTogether.broadcastPlaybackState(
                        animeId = uiState.anime?.id ?: animeId,
                        episodeNumber = uiState.currentEpisode?.number ?: episodeNumber,
                        positionMs = playerState.positionMs,
                        isPlaying = playerState.isPlaying,
                        playbackSpeed = playerState.playbackSpeed,
                    )
                    playerToastText = uiStrings.getString(TextRes.string.aninya_playback_position_sent_to_everyone)
                    lastScreenshotUri = null
                },
                onSendReaction = { watchTogether.sendReaction(it) },
                onSendChat = { watchTogether.sendChatMessage(it) },
                onDismiss = { watchTogetherDialogVisible = false },
            )
        }
    }
}

@Composable
private fun GlassBadge(
    text: String,
    accent: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val bg = if (accent) MaterialTheme.colorScheme.primaryContainer else Color(0x991A1A26)
    val fg = if (accent) MaterialTheme.colorScheme.primary else Color.White
    Surface(
        onClick = onClick ?: {},
        enabled = onClick != null,
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Text(
            text = text,
            color = fg,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

private fun currentWindowBrightness(activity: Activity?, context: Context): Float {
    val winBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
    if (winBrightness in 0f..1f) return winBrightness
    val sys = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
    }.getOrDefault(128)
    return (sys / 255f).coerceIn(0.05f, 1f)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
