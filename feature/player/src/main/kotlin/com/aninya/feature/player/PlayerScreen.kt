package com.aninya.feature.player

import com.aninya.core.common.R as TextRes
import kotlinx.coroutines.flow.first
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.AnimePlayerOverride
import com.aninya.core.player.AniNyaMpvSurface
import com.aninya.core.player.ExternalPlayerLauncher
import com.aninya.core.player.LocalCastServer
import com.aninya.core.player.MpvPlayerEngine
import com.aninya.core.player.PlayerMediaSessionController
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
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val SPEED_PRESETS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private const val QUICK_OP_JUMP_MS = 85_000L

private enum class GestureAxis { NONE, BRIGHTNESS, VOLUME, SEEK }

private data class DoubleTapHud(val label: String, val isLeft: Boolean)

private data class AutoSkipUndoState(
    val id: Long = System.nanoTime(),
    val label: String,
    val restorePositionMs: Long,
)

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
    initialPositionMs: Long = 0L,
    localVideoUri: String? = null,
    localVideoTitle: String? = null,
    localVideoHeaders: Map<String, String> = emptyMap(),
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var remoteInteraction by remember { mutableStateOf(0) }
    val engine = remember(context) { MpvPlayerEngine(context) }
    val watchTogether = remember(viewModel.sharedOkHttpClient) {
        WatchTogetherClient(baseOkHttpClient = viewModel.sharedOkHttpClient)
    }
    val castServer = remember(viewModel.sharedOkHttpClient) {
        LocalCastServer(baseOkHttpClient = viewModel.sharedOkHttpClient)
    }
    val coroutineScope = rememberCoroutineScope()

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playerState by engine.state.collectAsStateWithLifecycle()
    val watchTogetherState by watchTogether.state.collectAsStateWithLifecycle()
    var pendingRoomState by remember(watchTogetherState.roomCode) { mutableStateOf<SyncPlayEvent?>(null) }
    var loadedEpisode by remember(engine) { mutableStateOf<Int?>(null) }
    val castState by castServer.state.collectAsStateWithLifecycle()

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var qualityMenuExpanded by remember { mutableStateOf(false) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var anime4kMenuExpanded by remember { mutableStateOf(false) }
    var overflowMenuExpanded by remember { mutableStateOf(false) }
    var tracksDialogVisible by remember { mutableStateOf(false) }
    var proDialogVisible by remember { mutableStateOf(false) }
    var castDialogVisible by remember { mutableStateOf(false) }
    var sleepDialogVisible by remember { mutableStateOf(false) }
    var screenshotDialogVisible by remember { mutableStateOf(false) }
    var episodesDialogVisible by remember { mutableStateOf(false) }
    var watchTogetherDialogVisible by remember { mutableStateOf(false) }
    var statsOverlayVisible by remember { mutableStateOf(false) }
    var autoNextSecondsLeft by remember { mutableStateOf<Int?>(null) }
    var isPortraitMode by remember { mutableStateOf(false) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableFloatStateOf(0f) }

    // Watch Together: летающие реакции и защита от эха
    var floatingReactions by remember { mutableStateOf<List<WatchTogetherReaction>>(emptyList()) }
    var suppressSyncUntilMs by remember { mutableLongStateOf(0L) }

    // Таймер сна
    var sleepTimerOption by remember { mutableStateOf(SleepTimerOption.OFF) }
    var sleepRemainingSec by remember { mutableStateOf<Int?>(null) }

    // Плашка уведомления (скриншот / режим экрана / субтитры / таймер сна / Player Pro)
    var playerToastText by remember { mutableStateOf<String?>(null) }
    var lastScreenshotUri by remember { mutableStateOf<Uri?>(null) }

    // Применяем актуальный прокси в libmpv сразу после инициализации движка.
    LaunchedEffect(engine) {
        engine.setProxyConfig(viewModel.currentProxyConfig)
    }

    // Автоподключение к комнате Watch Together по диплинку aninya://room/NYA-XXXX
    LaunchedEffect(initialRoomCode) {
        if (!initialRoomCode.isNullOrBlank() && localVideoUri.isNullOrBlank()) {
            watchTogether.joinRoom(
                rawCode = initialRoomCode,
                nickname = "Отаку",
                animeId = animeId,
                episodeNumber = episodeNumber,
                isHost = false,
            )
            playerToastText = "👥 Подключение к комнате ${WatchTogetherClient.normalizeRoomCode(initialRoomCode)}"
        }
    }

    DisposableEffect(watchTogether, castServer) {
        onDispose {
            watchTogether.release()
            castServer.release()
        }
    }

    // Приём удалённых событий синхронизации Watch Together
    LaunchedEffect(watchTogether) {
        watchTogether.remoteEvents.collect { ev ->
            when (ev.type) {
                SyncPlayEventType.JOIN -> {
                    playerToastText = "👥 ${ev.nickname} зашёл в комнату"
                    lastScreenshotUri = null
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
                    pendingRoomState = ev.copy(positionMs = WatchTogetherClient.compensatePositionMs(ev))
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

    // Кнопка «−5 сек + временные субтитры» (с корректным сбросом таймера при повторных нажатиях)
    var tempSubBannerVisible by remember { mutableStateOf(false) }
    var tempSubJob by remember { mutableStateOf<Job?>(null) }
    var tempSubActiveId by remember { mutableStateOf<Int?>(null) }
    var tempSubRestoreSid by remember { mutableStateOf<Int?>(null) }

    // Автопропуск OP/ED (запоминаем пропущенные сегменты на серию, чтобы не зацикливаться)
    var autoSkippedKeys by remember(uiState.currentEpisode?.number) { mutableStateOf(emptySet<String>()) }
    var autoSkipUndo by remember(uiState.currentEpisode?.number) { mutableStateOf<AutoSkipUndoState?>(null) }

    val latestHasNext by rememberUpdatedState(uiState.hasNextEpisode)
    val latestHasPrev by rememberUpdatedState(uiState.hasPreviousEpisode)
    val latestPlaying by rememberUpdatedState(playerState.isPlaying)
    val latestVideoWidth by rememberUpdatedState(playerState.videoWidth)
    val latestVideoHeight by rememberUpdatedState(playerState.videoHeight)
    val latestBackgroundAudio by rememberUpdatedState(uiState.backgroundAudioEnabled)

    // На ON_STOP ВСЕГДА ставим на паузу (исправляет звук после закрытия окна PiP!),
    // кроме случая, когда пользователь явно включил «Фоновый звук».
    DisposableEffect(lifecycleOwner, engine) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                val st = engine.state.value
                if (!latestBackgroundAudio && st.isPlaying) {
                    engine.setPaused(true)
                }
                viewModel.saveProgress(st.positionMs, st.durationMs)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Выбор внешнего файла субтитров (.ass / .srt / .vtt)
    val externalSubLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val copied = withContext(Dispatchers.IO) { copyExternalSubtitleToCache(context, uri) }
                if (copied != null) {
                    engine.addExternalSubtitle(copied.first, copied.second)
                    playerToastText = "Подключены субтитры: ${copied.second}"
                    lastScreenshotUri = null
                } else {
                    playerToastText = "Не удалось прочитать файл субтитров"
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
                    playerToastText = "Подключена озвучка: ${copied.second}"
                    lastScreenshotUri = null
                } else {
                    playerToastText = "Не удалось прочитать аудиофайл"
                    lastScreenshotUri = null
                }
            }
        }
    }

    fun captureCleanFrame(includeSubtitles: Boolean) {
        coroutineScope.launch {
            val outDir = File(context.cacheDir, "screenshots").apply { mkdirs() }
            withContext(Dispatchers.IO) { pruneOldScreenshots(outDir) }
            val outFile = File(outDir, "frame_${System.currentTimeMillis()}.png")
            val ok = withContext(Dispatchers.IO) {
                engine.captureScreenshot(outFile, includeSubtitles = includeSubtitles)
            }
            if (ok) {
                val result = withContext(Dispatchers.IO) {
                    persistScreenshotToGalleryAndGetShareUri(
                        context = context,
                        cacheFile = outFile,
                        animeTitle = uiState.anime?.titleRu ?: uiState.localVideoTitle ?: "AniNya",
                        episodeNumber = uiState.currentEpisode?.number,
                    )
                }
                lastScreenshotUri = result.shareUri
                playerToastText = when {
                    result.savedToGallery && includeSubtitles -> "Кадр с субтитрами сохранён в Pictures/AniNya"
                    result.savedToGallery -> "Чистый кадр сохранён в Pictures/AniNya"
                    includeSubtitles -> "Кадр с субтитрами готов — нажмите «Поделиться»"
                    else -> "Кадр готов — нажмите «Поделиться»"
                }
            } else {
                lastScreenshotUri = null
                playerToastText = "Не удалось сохранить кадр"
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

    // Тиканье таймера сна по минутам
    LaunchedEffect(sleepTimerOption) {
        val mins = sleepTimerOption.minutes
        if (mins != null) {
            countDownTo(SystemClock.elapsedRealtime() + mins * 60_000L, SystemClock::elapsedRealtime) {
                sleepRemainingSec = it
            }
            engine.setPaused(true)
            viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
            sleepTimerOption = SleepTimerOption.OFF
            sleepRemainingSec = null
            lastScreenshotUri = null
            playerToastText = "🌙 Таймер сна сработал — пауза"
        } else {
            sleepRemainingSec = null
        }
    }

    // Загрузка либо локального/прямого (TorrServe HTTP) видео, либо эпизода аниме
    LaunchedEffect(localVideoUri, localVideoTitle, animeId, episodeNumber, providerId, voiceover, initialPositionMs) {
        if (!localVideoUri.isNullOrBlank()) {
            val isDirectHttp = localVideoUri.startsWith("http://", ignoreCase = true) ||
                localVideoUri.startsWith("https://", ignoreCase = true)
            if (isDirectHttp) {
                viewModel.loadLocalVideo(
                    resolvedUrl = localVideoUri,
                    title = localVideoTitle ?: "TorrServe",
                    initialPositionMs = initialPositionMs,
                    headers = localVideoHeaders,
                )
            } else {
                val resolved = withContext(Dispatchers.IO) {
                    resolveLocalVideoUrl(context, localVideoUri)
                }
                val displayTitle = withContext(Dispatchers.IO) {
                    resolveLocalVideoTitle(context, localVideoUri, localVideoTitle)
                }
                if (resolved != null) {
                    viewModel.loadLocalVideo(
                        resolvedUrl = resolved,
                        title = displayTitle,
                        initialPositionMs = initialPositionMs,
                    )
                } else {
                    playerToastText = "Не удалось открыть локальный видеофайл"
                }
            }
        } else {
            viewModel.load(
                animeId = animeId,
                episodeNumber = episodeNumber,
                providerId = providerId,
                voiceover = voiceover,
                offlineQuality = offlineQuality,
                initialPositionMs = initialPositionMs,
            )
        }
    }

    // Применяем глобальные настройки Player Pro и пер-аниме профиль при загрузке аниме или изменении настроек.
    var appliedPerAnimeKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(
        uiState.anime?.id,
        uiState.activeAnimeOverride,
        uiState.preferredAnime4kPreset,
        uiState.hwDecMode,
        uiState.debandEnabled,
        uiState.audioBoostPercent,
        uiState.nightAudioMode,
        uiState.subFontScale,
        uiState.subPosPercent,
        uiState.subAssOverride,
        uiState.subBackgroundBox,
    ) {
        val ov = uiState.activeAnimeOverride
        val targetPreset = ov?.anime4kPreset ?: uiState.preferredAnime4kPreset
        if (engine.state.value.anime4kPreset != targetPreset) {
            engine.setAnime4kPreset(targetPreset)
        }
        val targetHwDec = ov?.hwDecMode ?: uiState.hwDecMode
        if (engine.state.value.hwDecMode != targetHwDec) {
            engine.setHwDecMode(targetHwDec)
        }
        val targetDeband = ov?.debandEnabled ?: uiState.debandEnabled
        if (engine.state.value.debandEnabled != targetDeband) {
            engine.setDeband(targetDeband)
        }
        val targetBoost = ov?.audioBoostPercent ?: uiState.audioBoostPercent
        if (engine.state.value.audioBoostPercent != targetBoost) {
            engine.setAudioBoost(targetBoost)
        }
        if (engine.state.value.nightAudioMode != uiState.nightAudioMode) {
            engine.setNightAudioMode(uiState.nightAudioMode)
        }
        if (abs(engine.state.value.subtitleScale - uiState.subFontScale) > 0.01f) {
            engine.setSubFontScale(uiState.subFontScale)
        }
        if (engine.state.value.subPosPercent != uiState.subPosPercent) {
            engine.setSubPosPercent(uiState.subPosPercent)
        }
        if (engine.state.value.subAssOverride != uiState.subAssOverride) {
            engine.setSubAssOverride(uiState.subAssOverride)
        }
        if (engine.state.value.subBackgroundBox != uiState.subBackgroundBox) {
            engine.setSubBackgroundBox(uiState.subBackgroundBox)
        }

        val animeKey = "${uiState.anime?.id}:${ov.hashCode()}"
        if (ov != null && appliedPerAnimeKey != animeKey) {
            appliedPerAnimeKey = animeKey
            ov.speed?.let { engine.setSpeed(it) }
            ov.subDelayMs?.let { engine.setSubDelayMs(it) }
            ov.audioDelayMs?.let { engine.setAudioDelayMs(it) }
            ov.aspectMode?.let { modeName ->
                VideoAspectMode.entries.firstOrNull { it.name == modeName }?.let { engine.setAspectMode(it) }
            }
        }
    }

    // Обновляем тех-диагностику libmpv раз в секунду ТОЛЬКО когда включён Stats for Nerds.
    LaunchedEffect(statsOverlayVisible) {
        while (statsOverlayVisible) {
            engine.refreshDiagnostics()
            delay(1_000L)
        }
    }

    // Как только известна длительность серии — дообогащаем AniSkip таймкодами (если нужно).
    LaunchedEffect(uiState.currentEpisode?.number, playerState.durationMs) {
        if (playerState.durationMs > 0L) {
            viewModel.refreshSkipTimesWithDuration(playerState.durationMs)
        }
    }

    // Фоллбэк таймкодов OP/ED на MKV-главы, если AniLiberty/AniSkip не вернули сегменты.
    LaunchedEffect(playerState.chapters, playerState.durationMs, uiState.skipTimes.segments.size) {
        if (playerState.chapters.isNotEmpty() && uiState.skipTimes.segments.isEmpty()) {
            viewModel.applyChapterSkipFallback(playerState.chapters, playerState.durationMs)
        }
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

    LaunchedEffect(uiState.anime?.titleRu, uiState.localVideoTitle, uiState.currentEpisode?.number, playerState.durationMs) {
        val title = uiState.anime?.titleRu ?: uiState.localVideoTitle ?: "AniNya"
        val ep = uiState.currentEpisode?.number?.let { "Серия $it" } ?: if (uiState.isLocalVideo) "Локальный файл" else ""
        mediaSessionController.updateMetadata(title, ep, playerState.durationMs)
    }

    // Запрашиваем/освобождаем AudioFocus через onPlaybackStateChanged (не сбрасывает фокус при transient loss!).
    LaunchedEffect(playerState.isPlaying) {
        mediaSessionController.onPlaybackStateChanged(playerState.isPlaying)
    }

    LaunchedEffect(
        playerState.isPlaying,
        playerState.isBuffering,
        playerState.positionMs / 1000L,
        playerState.playbackSpeed,
        uiState.hasNextEpisode,
        uiState.hasPreviousEpisode,
    ) {
        mediaSessionController.updatePlaybackState(
            isPlaying = playerState.isPlaying,
            isBuffering = playerState.isBuffering,
            positionMs = playerState.positionMs,
            speed = playerState.playbackSpeed,
            hasNext = uiState.hasNextEpisode,
            hasPrevious = uiState.hasPreviousEpisode,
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
    DisposableEffect(activity) {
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
            tempSubJob?.cancel()
            viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
            mediaSessionController.release()
            engine.release()
            // Выполняем отложенное авто-удаление скачанных просмотренных серий ПОСЛЕ закрытия файла libmpv!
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

    // Загружаем HLS/MP4/локальный/SAF поток в libmpv при смене серии, качества или озвучки.
    LaunchedEffect(engine, uiState.anime?.id, uiState.currentEpisode?.number, uiState.activeStream) {
        val rawStream = uiState.activeStream ?: return@LaunchedEffect
        val preparedStream = if (rawStream.url.startsWith("content://", ignoreCase = true) ||
            rawStream.subtitleTrackUrls.any { it.url.startsWith("content://", ignoreCase = true) } ||
            rawStream.audioTrackUrls.any { it.url.startsWith("content://", ignoreCase = true) }
        ) {
            withContext(Dispatchers.IO) {
                val resolvedVideo = if (rawStream.url.startsWith("content://", ignoreCase = true)) {
                    resolveLocalVideoUrl(context, rawStream.url) ?: rawStream.url
                } else {
                    rawStream.url
                }
                val resolvedSubs = rawStream.subtitleTrackUrls.mapNotNull { track ->
                    if (track.url.startsWith("content://", ignoreCase = true)) {
                        val (path, _) = copyExternalSubtitleToCache(context, Uri.parse(track.url)) ?: return@mapNotNull null
                        track.copy(url = path)
                    } else {
                        track
                    }
                }
                val resolvedAudio = rawStream.audioTrackUrls.mapNotNull { track ->
                    if (track.url.startsWith("content://", ignoreCase = true)) {
                        val (path, _) = copyExternalAudioToCache(context, Uri.parse(track.url)) ?: return@mapNotNull null
                        track.copy(url = path)
                    } else {
                        track
                    }
                }
                rawStream.copy(
                    url = resolvedVideo,
                    subtitleTrackUrls = resolvedSubs,
                    audioTrackUrls = resolvedAudio,
                )
            }
        } else {
            rawStream
        }
        engine.setProxyConfig(viewModel.currentProxyConfig, preparedStream.url)
        loadedEpisode = null
        engine.loadStream(preparedStream, startPositionMs = uiState.resumePositionMs)
        val file = PlaybackFile(uiState.anime?.id ?: return@LaunchedEffect,
            uiState.currentEpisode?.number ?: return@LaunchedEffect, rawStream)
        if (engine.state.first { it.isReady || it.error != null }.isReady) {
            viewModel.playbackFiles.ready(file)
            loadedEpisode = file.episode
        }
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
    // Consume each end event once. Moving to the next episode changes UI state
    // before mpv clears isEnded for the previous file.
    LaunchedEffect(playerState.isEnded) {
        autoNextSecondsLeft = null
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
        val stop = sleepTimerOption == SleepTimerOption.END_OF_EPISODE
        when (current.endAction(stop, watchTogetherState.isConnected)) {
            EpisodeEndAction.STOP_TIMER -> {
                engine.setPaused(true)
                sleepTimerOption = SleepTimerOption.OFF
                lastScreenshotUri = null
                playerToastText = resources.getString(TextRes.string.aninya_episode_finished_sleep_timer_stopped_playback)
            }
            EpisodeEndAction.PLAY_NEXT -> viewModel.playNextEpisode()
            EpisodeEndAction.STAY -> {
                if (!current.autoNextEpisode || !current.hasNextEpisode || watchTogetherState.isConnected ||
                    current.isLoading || current.error != null
                ) return@LaunchedEffect
                for (remaining in current.autoNextCountdownSec.coerceIn(3, 15) downTo 1) {
                    autoNextSecondsLeft = remaining
                    delay(1_000L)
                    if (autoNextSecondsLeft == null || !viewModel.playbackFiles.isPlaying(file) ||
                        watchTogetherState.isConnected || viewModel.uiState.value.currentEpisode?.number != file.episode
                    ) {
                        autoNextSecondsLeft = null
                        return@LaunchedEffect
                    }
                }
                autoNextSecondsLeft = null
                viewModel.playNextEpisode()
            }
        }
    }

    // Автоскрытие контролов через 4 секунды во время воспроизведения.
    LaunchedEffect(
        remoteInteraction,
        controlsVisible,
        playerState.isPlaying,
        isSeeking,
        qualityMenuExpanded,
        speedMenuExpanded,
        anime4kMenuExpanded,
        overflowMenuExpanded,
        tracksDialogVisible,
        proDialogVisible,
        castDialogVisible,
    ) {
        if (
            controlsVisible &&
            playerState.isPlaying &&
            !isSeeking &&
            !qualityMenuExpanded &&
            !speedMenuExpanded &&
            !anime4kMenuExpanded &&
            !overflowMenuExpanded &&
            !tracksDialogVisible &&
            !proDialogVisible &&
            !castDialogVisible
        ) {
            delay(uiState.controlsTimeoutSeconds * 1000L)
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
    LaunchedEffect(autoSkipUndo?.id) {
        val currentUndo = autoSkipUndo ?: return@LaunchedEffect
        delay(5_500L)
        if (autoSkipUndo?.id == currentUndo.id) {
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
            autoSkipUndo = AutoSkipUndoState(
                label = "${seg.type.labelRu} пропущен",
                restorePositionMs = restoreMs,
            )
        }
    }

    // Кнопка «−5 сек + временные субтитры на 8 сек»
    // Повторное нажатие в течение 8 сек корректно сбрасывает таймер, сохраняя исходный sid!
    fun triggerReplay5WithSubtitles() {
        val targetPos = (engine.state.value.positionMs - 5_000L).coerceAtLeast(0L)
        engine.seekBy(-5_000L)
        broadcastSyncIfActive(posMs = targetPos)
        val subs = engine.state.value.subtitleTracks
        val currentSid = engine.state.value.selectedSubtitleId

        if (tempSubJob?.isActive == true && tempSubActiveId != null) {
            val activeTempId = tempSubActiveId
            val restoreSid = tempSubRestoreSid
            tempSubBannerVisible = true
            tempSubJob?.cancel()
            tempSubJob = coroutineScope.launch {
                delay(8_000L)
                if (engine.state.value.selectedSubtitleId == activeTempId) {
                    engine.selectSubtitleTrack(restoreSid)
                }
                tempSubBannerVisible = false
                tempSubActiveId = null
            }
            return
        }

        if (subs.isNotEmpty() && currentSid == null) {
            val preferredSub = subs.firstOrNull { track ->
                val lang = track.lang?.lowercase().orEmpty()
                val title = track.title?.lowercase().orEmpty()
                lang.startsWith("ru") || title.contains("рус") || title.contains("rus")
            } ?: subs.first()
            val tempSubId = preferredSub.id
            tempSubRestoreSid = currentSid
            tempSubActiveId = tempSubId
            engine.selectSubtitleTrack(tempSubId)
            tempSubBannerVisible = true
            tempSubJob?.cancel()
            tempSubJob = coroutineScope.launch {
                delay(8_000L)
                if (engine.state.value.selectedSubtitleId == tempSubId) {
                    engine.selectSubtitleTrack(tempSubRestoreSid)
                }
                tempSubBannerVisible = false
                tempSubActiveId = null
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
                    val target = (current.positionMs + direction * uiState.seekStepSeconds * 1000L)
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
                    .pointerInput(isLocked, uiState.doubleTapSeekSec, uiState.holdPlaybackSpeed) {
                        val seekStepMs = uiState.doubleTapSeekSec.coerceIn(5, 60) * 1_000L
                        val seekSecLabel = uiState.doubleTapSeekSec.coerceIn(5, 60)
                        val holdSpeed = uiState.holdPlaybackSpeed.coerceIn(1.25f, 3.0f)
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
                                        doubleTapHud = DoubleTapHud("−$seekSecLabel сек", isLeft = true)
                                    }
                                    offset.x > w * 0.65f -> {
                                        val nextPos = (curPos + seekStepMs).coerceAtMost(dur)
                                        engine.seekBy(seekStepMs)
                                        broadcastSyncIfActive(posMs = nextPos)
                                        doubleTapHud = DoubleTapHud("+$seekSecLabel сек", isLeft = false)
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
                                    engine.setSpeed(holdSpeed)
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
                            var lastAppliedVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            var currentVolFraction = lastAppliedVol.toFloat() / maxVol
                            var lastVolIpcMs = 0L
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
                                        val nowMs = SystemClock.uptimeMillis()
                                        if (
                                            targetVol != lastAppliedVol &&
                                            (nowMs - lastVolIpcMs >= 40L || targetVol == 0 || targetVol == maxVol)
                                        ) {
                                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                            lastAppliedVol = targetVol
                                            lastVolIpcMs = nowMs
                                        }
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

        // Верхняя плашка 2.0x при длинном удержании
        AnimatedVisibility(
            visible = isBoost2x,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 20.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xCC09090D),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FastForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "2.0x ускорение",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        // Индикатор свайпа яркости / громкости
        brightnessHud?.let { level ->
            GestureLevelHud(
                icon = Icons.Rounded.BrightnessHigh,
                percent = (level * 100).roundToInt(),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 36.dp),
            )
        }
        volumeHud?.let { level ->
            GestureLevelHud(
                icon = if (level <= 0.01f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                percent = (level * 100).roundToInt(),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 36.dp),
            )
        }

        // Превью горизонтальной перемотки ИЛИ живого скраббинга полосы прогресса
        val liveScrubTargetMs = if (isSeeking && playerState.durationMs > 0L) {
            (seekFraction * playerState.durationMs).toLong().coerceIn(0L, playerState.durationMs)
        } else {
            null
        }
        val previewTargetMs = horizontalSeekTargetMs ?: liveScrubTargetMs
        previewTargetMs?.let { targetMs ->
            val deltaMs = if (horizontalSeekTargetMs != null) horizontalSeekDeltaMs else targetMs - playerState.positionMs
            val sign = if (deltaMs >= 0L) "+" else "−"
            val deltaLabel = "$sign${formatTime(abs(deltaMs))}"
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xCC09090D),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "${formatTime(targetMs)} / ${formatTime(playerState.durationMs)}",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = deltaLabel,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        // Индикатор двойного тапа ±10 сек / +85 сек
        doubleTapHud?.let { hud ->
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xB309090D),
                modifier = Modifier
                    .align(if (hud.isLeft) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 42.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (hud.isLeft) Icons.Rounded.FastRewind else Icons.Rounded.FastForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(hud.label, color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Баннер временных субтитров / GPU-фоллбэка
        val statusBanner = playerState.shaderFallbackMessage
            ?: if (tempSubBannerVisible) "Субтитры включены на 8 сек" else null
        AnimatedVisibility(
            visible = statusBanner != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = if (controlsVisible) 66.dp else 18.dp),
        ) {
            statusBanner?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xCC1A1A26),
                ) {
                    Text(
                        text = msg,
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }

        // Ошибка загрузки/плеера с кнопкой «Повторить» (сохраняет resumePositionMs!)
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
                                val resumePos = maxOf(playerState.positionMs, uiState.resumePositionMs)
                                if (uiState.isLocalVideo && !localVideoUri.isNullOrBlank()) {
                                    coroutineScope.launch {
                                        val freshUrl = withContext(Dispatchers.IO) {
                                            resolveLocalVideoUrl(context, localVideoUri)
                                        }
                                        if (freshUrl != null) {
                                            viewModel.loadLocalVideo(freshUrl, uiState.localVideoTitle, resumePos)
                                        }
                                    }
                                } else if (uiState.error != null || uiState.activeStream == null) {
                                    viewModel.retryLoad(currentPositionMs = resumePos)
                                } else {
                                    uiState.activeStream?.let { stream ->
                                        engine.setProxyConfig(viewModel.currentProxyConfig, stream.url)
                                        engine.loadStream(stream, startPositionMs = resumePos)
                                    }
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("Повторить")
                        }
                        OutlinedButton(onClick = onBack, shape = RoundedCornerShape(999.dp)) {
                            Text("Назад", color = Color.White)
                        }
                    }
                }
            }
        }

        // Плавающая кнопка пропуска OP/ED/Recap (AniLiberty + AniSkip + MKV Chapters)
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

        // Плашка отмены автопропуска OP/ED (на BottomStart — видна надёжно без конфликта с activeSkipSegment)
        val hasLiveChat = watchTogetherState.isConnected && watchTogetherState.messages.isNotEmpty()
        AnimatedVisibility(
            visible = autoSkipUndo != null && !isLocked,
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
                        text = "${undo.label} • Вернуть",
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
                            contentDescription = "Разблокировать",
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
                        IconButton(
                            onClick = {
                                viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                                onBack()
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад", tint = Color.White)
                        }
                        // Keep Back and More reachable even when badges exceed the available width.
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = buildString {
                                        append(uiState.anime?.titleRu ?: uiState.localVideoTitle ?: "AniNya")
                                        uiState.currentEpisode?.let { append(" • Серия ${it.number}") }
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
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                // Ненавязчивый индикатор режима Инкогнито
                                if (uiState.incognitoMode) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = Color(0x991A1A26),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.VisibilityOff,
                                                contentDescription = "Инкогнито",
                                                tint = Color(0xFFCBD5E1),
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = "Инкогнито",
                                                color = Color(0xFFCBD5E1),
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        }
                                    }
                                }

                                // Активный статус-бейдж трансляции, комнаты или таймера сна
                                if (castState.isRunning) {
                                    GlassBadge(
                                        text = "📺 Cast",
                                        accent = true,
                                        onClick = { castDialogVisible = true },
                                    )
                                }
                                if (watchTogetherState.roomCode != null) {
                                    GlassBadge(
                                        text = "👥 ${watchTogetherState.roomCode} (${watchTogetherState.peerCount})",
                                        accent = true,
                                        onClick = { watchTogetherDialogVisible = true },
                                    )
                                }
                                if (sleepTimerOption != SleepTimerOption.OFF) {
                                    val sleepBadge = when {
                                        sleepTimerOption == SleepTimerOption.END_OF_EPISODE -> "🌙 Серия"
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

                                // Выбор качества (скрыт для локального файла с одним потоком)
                                if (!uiState.isLocalVideo || uiState.availableStreams.size > 1) {
                                    Box {
                                        GlassBadge(
                                            text = uiState.activeStream?.quality ?: "Auto",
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
                                }

                                // Дорожки / Субтитры / Масштаб / Автопропуск
                                IconButton(
                                    onClick = {
                                        engine.refreshTracks()
                                        tracksDialogVisible = true
                                    },
                                ) {
                                    Icon(Icons.Rounded.Tune, contentDescription = "Дорожки и субтитры", tint = Color.White)
                                }

                                // Поворот ориентации (Альбом ↔ Портрет)
                                IconButton(
                                    onClick = {
                                        isPortraitMode = !isPortraitMode
                                        activity?.requestedOrientation = if (isPortraitMode) {
                                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                        } else {
                                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                        }
                                    },
                                ) {
                                    Icon(Icons.Rounded.ScreenRotation, contentDescription = "Повернуть экран", tint = Color.White)
                                }

                                // Блокировка экрана
                                IconButton(onClick = { isLocked = true }) {
                                    Icon(Icons.Rounded.LockOpen, contentDescription = "Заблокировать", tint = Color.White)
                                }
                            }
                        }
                        // Компактное меню дополнительных инструментов
                        Box {
                            val moreLabel = stringResource(TextRes.string.aninya_more)
                            IconButton(
                                onClick = { overflowMenuExpanded = true },
                                modifier = Modifier.semantics { contentDescription = moreLabel },
                            ) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = null, tint = Color.White)
                            }
                            DropdownMenu(
                                expanded = overflowMenuExpanded,
                                onDismissRequest = { overflowMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(TextRes.string.aninya_sleep_timer)) },
                                    leadingIcon = { Icon(Icons.Rounded.Bedtime, contentDescription = null) },
                                    onClick = {
                                        overflowMenuExpanded = false
                                        sleepDialogVisible = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Настройки Player Pro") },
                                    leadingIcon = { Icon(Icons.Rounded.Equalizer, contentDescription = null) },
                                    onClick = {
                                        overflowMenuExpanded = false
                                        engine.refreshTracks()
                                        engine.refreshChapters()
                                        proDialogVisible = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Транслировать на ТВ") },
                                    leadingIcon = { Icon(Icons.Rounded.Cast, contentDescription = null) },
                                    onClick = {
                                        overflowMenuExpanded = false
                                        val stream = uiState.activeStream
                                        if (stream != null) {
                                            val title = uiState.anime?.titleRu ?: uiState.localVideoTitle ?: "AniNya"
                                            val epLabel = uiState.currentEpisode?.number?.let { "Серия $it" }
                                            castServer.start(stream, title, epLabel)
                                            coroutineScope.launch { castServer.discoverDlnaDevices() }
                                        }
                                        castDialogVisible = true
                                    },
                                )
                                if (!uiState.isLocalVideo) {
                                    DropdownMenuItem(
                                        text = { Text("Кинотеатр вдвоём") },
                                        leadingIcon = { Icon(Icons.Rounded.Groups, contentDescription = null) },
                                        onClick = {
                                            overflowMenuExpanded = false
                                            watchTogetherDialogVisible = true
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Скриншот кадра") },
                                    leadingIcon = { Icon(Icons.Rounded.CameraAlt, contentDescription = null) },
                                    onClick = {
                                        overflowMenuExpanded = false
                                        screenshotDialogVisible = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Внешний плеер") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null) },
                                    onClick = {
                                        overflowMenuExpanded = false
                                        val active = uiState.activeStream ?: return@DropdownMenuItem
                                        val launchStream = if (uiState.isLocalVideo && !localVideoUri.isNullOrBlank()) {
                                            active.copy(url = localVideoUri)
                                        } else {
                                            active
                                        }
                                        engine.setPaused(true)
                                        viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                                        val title = buildString {
                                            append(uiState.anime?.titleRu ?: uiState.localVideoTitle ?: "AniNya")
                                            uiState.currentEpisode?.let { append(" - Серия ${it.number}") }
                                        }
                                        ExternalPlayerLauncher.openStream(
                                            context = context,
                                            stream = launchStream,
                                            title = title,
                                            positionMs = playerState.positionMs,
                                        )
                                    },
                                )
                                if (PlayerPipHelper.isSupported(activity)) {
                                    DropdownMenuItem(
                                        text = { Text("Картинка в картинке") },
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
                                    contentDescription = "-5 сек + субтитры",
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
                                contentDescription = if (playerState.isPlaying) "Пауза" else "Воспроизвести",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier
                                    .padding(16.dp)
                                    .size(34.dp),
                            )
                        }
                        Surface(
                            onClick = {
                                val nextPos = (playerState.positionMs + 10_000L).coerceAtMost(playerState.durationMs.coerceAtLeast(1L))
                                engine.seekBy(10_000L)
                                broadcastSyncIfActive(posMs = nextPos)
                            },
                            shape = CircleShape,
                            color = Color(0x9909090D),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Forward10,
                                contentDescription = "+10 сек",
                                tint = Color.White,
                                modifier = Modifier
                                    .padding(12.dp)
                                    .size(28.dp),
                            )
                        }
                    }

                    // Быстрая полоска реакций поверх плеера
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
                        val sliderValue = if (isSeeking) {
                            seekFraction
                        } else {
                            (playerState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        }
                        val displayedPosMs = if (isSeeking) {
                            (seekFraction * durationMs).toLong().coerceIn(0L, durationMs)
                        } else {
                            playerState.positionMs
                        }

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
                                value = sliderValue,
                                onValueChange = { frac ->
                                    isSeeking = true
                                    seekFraction = frac
                                },
                                onValueChangeFinished = {
                                    isSeeking = false
                                    val targetMs = (seekFraction * durationMs).toLong()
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
                                text = "${formatTime(displayedPosMs)} / ${formatTime(playerState.durationMs)}",
                                color = if (isSeeking) MaterialTheme.colorScheme.primary else Color.White,
                                style = MaterialTheme.typography.labelLarge,
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                // Быстрый прыжок +85с (пропуск опенинга без маркеров)
                                GlassBadge(
                                    text = "+85с",
                                    onClick = {
                                        val targetPos = (playerState.positionMs + QUICK_OP_JUMP_MS)
                                            .coerceAtMost(playerState.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
                                        engine.seekBy(QUICK_OP_JUMP_MS)
                                        broadcastSyncIfActive(posMs = targetPos)
                                        doubleTapHud = DoubleTapHud("+85 сек (OP)", isLeft = false)
                                    },
                                )

                                // Циклическое переключение масштаба Fit / Fill / Stretch / 16:9
                                GlassBadge(
                                    text = playerState.aspectMode.shortBadge,
                                    accent = playerState.aspectMode != VideoAspectMode.FIT,
                                    onClick = {
                                        val all = VideoAspectMode.entries
                                        val next = all[(playerState.aspectMode.ordinal + 1) % all.size]
                                        engine.setAspectMode(next)
                                        lastScreenshotUri = null
                                        playerToastText = "Экран: ${next.label}"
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
                                        text = "Серии",
                                        onClick = { episodesDialogVisible = true },
                                    )
                                }

                                if (uiState.hasNextEpisode) {
                                    GlassBadge(
                                        text = "След. серия",
                                        accent = true,
                                        onClick = {
                                            viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                                            val curNum = uiState.currentEpisode?.number ?: episodeNumber
                                            val nextEp = uiState.episodes.firstOrNull { it.number > curNum }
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

        // Плашка уведомления (скриншот + кнопка «Поделиться» с ClipData permissions, масштаб, таймер сна, внешние сабы)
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
                                        clipData = ClipData.newRawUri("AniNya Screenshot", uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    val chooser = Intent.createChooser(share, "Поделиться кадром").apply {
                                        clipData = ClipData.newRawUri("AniNya Screenshot", uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(chooser)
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
                                        text = "Поделиться",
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

        // Stats for Nerds тех-оверлей (только по запросу из Player Pro)
        if (statsOverlayVisible && !isInPictureInPicture) {
            StatsForNerdsOverlay(
                playerState = playerState,
                onClose = { statsOverlayVisible = false },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 64.dp),
            )
        }

        // Оверлей автоперехода к следующей серии
        val autoNextRemaining = autoNextSecondsLeft
        if (autoNextRemaining != null && !isInPictureInPicture) {
            val curEpNum = uiState.currentEpisode?.number
            val nextEp = curEpNum?.let { uiState.adjacent(it, forward = true) }
            if (nextEp != null) {
                AutoNextCountdownOverlay(
                    nextEpisodeNumber = nextEp.number,
                    nextEpisodeTitle = nextEp.title,
                    secondsLeft = autoNextRemaining,
                    onPlayNow = {
                        autoNextSecondsLeft = null
                        viewModel.playNextEpisode()
                    },
                    onCancel = {
                        autoNextSecondsLeft = null
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 20.dp, bottom = 92.dp),
                )
            }
        }

        // Модальное окно озвучек, дорожек, субтитров, масштаба и автопропуска
        if (tracksDialogVisible) {
            PlayerTracksDialog(
                playerState = playerState,
                autoSkipOpening = uiState.autoSkipOpening,
                autoSkipEnding = uiState.autoSkipEnding,
                availableVoiceovers = uiState.availableVoiceovers,
                activeProviderId = uiState.providerId,
                activeVoiceover = uiState.voiceover,
                isSwitchingVoiceover = uiState.isSwitchingVoiceover,
                onSelectVoiceover = { option ->
                    val currentPos = engine.state.value.positionMs
                    tracksDialogVisible = false
                    lastScreenshotUri = null
                    playerToastText = "Озвучка: ${option.studioName}"
                    viewModel.switchVoiceover(option, currentPos)
                },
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
                onSetSubtitleScale = { scale ->
                    engine.setSubFontScale(scale)
                    viewModel.setSubFontScale(scale)
                },
                onAdjustSubtitleDelay = { delta -> engine.setSubtitleDelay(playerState.subtitleDelaySec + delta) },
                onResetSubtitleDelay = { engine.setSubtitleDelay(0.0) },
                onSelectAspectMode = { mode ->
                    engine.setAspectMode(mode)
                    lastScreenshotUri = null
                    playerToastText = "Экран: ${mode.label}"
                },
                onToggleAutoSkipOpening = viewModel::toggleAutoSkipOpening,
                onToggleAutoSkipEnding = viewModel::toggleAutoSkipEnding,
                onDismiss = { tracksDialogVisible = false },
            )
        }

        // Диалог Player Pro (hwdec, Stats, A-B Loop, Audio Boost, Night Audio, Deband, Color EQ, Subtitles Pro, Chapters, Frame-step, Per-Anime Override)
        if (proDialogVisible) {
            PlayerProDialog(
                playerState = playerState,
                backgroundAudioEnabled = uiState.backgroundAudioEnabled,
                statsOverlayVisible = statsOverlayVisible,
                isLocalVideo = uiState.isLocalVideo,
                hasAnimeOverride = uiState.hasAnimeOverride,
                onAudioBoostChange = { pct ->
                    engine.setAudioBoost(pct)
                },
                onAudioBoostCommit = { pct ->
                    viewModel.setAudioBoostPercent(pct)
                },
                onNightAudioToggle = { enabled ->
                    engine.setNightAudioMode(enabled)
                    viewModel.setNightAudioMode(enabled)
                },
                onDebandToggle = { enabled ->
                    engine.setDeband(enabled)
                    viewModel.setDebandEnabled(enabled)
                },
                onHwDecModeSelect = { mode ->
                    engine.setHwDecMode(mode)
                    viewModel.setHwDecMode(mode)
                    lastScreenshotUri = null
                    playerToastText = "Декодер: ${mode.displayName}"
                },
                onBackgroundAudioToggle = { enabled ->
                    viewModel.setBackgroundAudioEnabled(enabled)
                },
                onToggleStatsOverlay = { enabled ->
                    statsOverlayVisible = enabled
                },
                onSetAbLoopA = {
                    engine.setAbLoopA()
                    lastScreenshotUri = null
                    playerToastText = "A–B Loop: точка A установлена"
                },
                onSetAbLoopB = {
                    engine.setAbLoopB()
                    lastScreenshotUri = null
                    playerToastText = "A–B Loop: зацикливание активно"
                },
                onClearAbLoop = {
                    engine.clearAbLoop()
                    lastScreenshotUri = null
                    playerToastText = "A–B Loop отключён"
                },
                onColorEqChange = { b, c, s, g ->
                    engine.setColorEq(b, c, s, g)
                },
                onSubDelayMsChange = { ms ->
                    engine.setSubDelayMs(ms)
                },
                onAudioDelayMsChange = { ms ->
                    engine.setAudioDelayMs(ms)
                },
                onSubFontScaleChange = { scale ->
                    engine.setSubFontScale(scale)
                },
                onSubFontScaleCommit = { scale ->
                    viewModel.setSubFontScale(scale)
                },
                onSubPosPercentChange = { pos ->
                    engine.setSubPosPercent(pos)
                },
                onSubPosPercentCommit = { pos ->
                    viewModel.setSubPosPercent(pos)
                },
                onSubAssOverrideSelect = { mode ->
                    engine.setSubAssOverride(mode)
                    viewModel.setSubAssOverride(mode)
                },
                onSubBackgroundBoxToggle = { enabled ->
                    engine.setSubBackgroundBox(enabled)
                    viewModel.setSubBackgroundBox(enabled)
                },
                onSelectSecondarySubtitle = { sid ->
                    engine.setSecondarySubTrack(sid)
                },
                onFrameStep = { forward ->
                    engine.frameStep(forward)
                },
                onSeekToChapter = { idx ->
                    engine.seekToChapter(idx)
                },
                onSaveAnimeOverride = {
                    viewModel.saveAnimeOverride(
                        AnimePlayerOverride(
                            anime4kPreset = playerState.anime4kPreset,
                            speed = playerState.playbackSpeed,
                            subDelayMs = playerState.subDelayMs,
                            audioDelayMs = playerState.audioDelayMs,
                            aspectMode = playerState.aspectMode.name,
                            debandEnabled = playerState.debandEnabled,
                            audioBoostPercent = playerState.audioBoostPercent,
                            hwDecMode = playerState.hwDecMode,
                        ),
                    )
                    lastScreenshotUri = null
                    playerToastText = "Настройки сохранены для этого аниме"
                },
                onClearAnimeOverride = {
                    viewModel.clearAnimeOverride()
                    lastScreenshotUri = null
                    playerToastText = "Персональные настройки аниме сброшены"
                },
                onDismiss = { proDialogVisible = false },
            )
        }

        // Диалог «Транслировать на ТВ» (Web-Cast LAN + DLNA/UPnP)
        if (castDialogVisible) {
            CastToTvDialog(
                context = context,
                state = castState,
                onStartOrRefresh = {
                    val stream = uiState.activeStream ?: return@CastToTvDialog
                    val title = uiState.anime?.titleRu ?: uiState.localVideoTitle ?: "AniNya"
                    val epLabel = uiState.currentEpisode?.number?.let { "Серия $it" }
                    castServer.start(stream, title, epLabel)
                },
                onDiscoverDevices = {
                    coroutineScope.launch { castServer.discoverDlnaDevices() }
                },
                onCastToDevice = { device ->
                    coroutineScope.launch {
                        val res = castServer.castToDlnaDevice(device)
                        lastScreenshotUri = null
                        playerToastText = if (res.isSuccess) {
                            "📺 Трансляция на ${device.friendlyName}"
                        } else {
                            "Не удалось подключиться к ${device.friendlyName}"
                        }
                    }
                },
                onStopCast = {
                    castServer.stop()
                    lastScreenshotUri = null
                    playerToastText = "Трансляция остановлена"
                },
                onCopyUrl = {
                    lastScreenshotUri = null
                    playerToastText = "Ссылка трансляции скопирована"
                },
                onDismiss = { castDialogVisible = false },
            )
        }

        if (sleepDialogVisible) {
            SleepTimerDialog(
                selected = sleepTimerOption,
                remainingSec = sleepRemainingSec,
                onSelect = { opt ->
                    sleepTimerOption = opt
                    lastScreenshotUri = null
                    playerToastText = if (opt == SleepTimerOption.OFF) {
                        "Таймер сна отключён"
                    } else {
                        "🌙 Таймер сна: ${opt.label}"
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
                        isHost = true,
                    )
                },
                onJoinRoom = { code, nick ->
                    watchTogether.joinRoom(
                        rawCode = code,
                        nickname = nick,
                        animeId = uiState.anime?.id ?: animeId,
                        episodeNumber = uiState.currentEpisode?.number ?: episodeNumber,
                        isHost = false,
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
                    playerToastText = "👥 Позиция отправлена всем участникам"
                    lastScreenshotUri = null
                },
                onSendReaction = { watchTogether.sendReaction(it) },
                onSendChat = { watchTogether.sendChatMessage(it) },
                onToggleHostOnlyControl = { enabled -> watchTogether.setHostOnlyControl(enabled) },
                onDismiss = { watchTogetherDialogVisible = false },
            )
        }
    }
}

@Composable
private fun GestureLevelHud(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    percent: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xCC09090D),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .width(120.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            LinearProgressIndicator(
                progress = { (percent / 100f).coerceIn(0f, 1f) },
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color(0x44FFFFFF),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
            )
            Text(
                text = "$percent%",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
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

private fun resolveLocalVideoUrl(context: Context, rawUri: String): String? {
    val trimmed = rawUri.trim()
    return when {
        trimmed.startsWith("content://", ignoreCase = true) -> runCatching {
            val uri = Uri.parse(trimmed)
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
            "fdclose://${pfd.detachFd()}"
        }.getOrNull()
        trimmed.startsWith("file://", ignoreCase = true) -> {
            runCatching { Uri.parse(trimmed).path }.getOrNull() ?: trimmed.removePrefix("file://")
        }
        else -> trimmed.takeIf { it.isNotBlank() }
    }
}

private fun resolveLocalVideoTitle(context: Context, rawUri: String, explicitTitle: String?): String {
    if (!explicitTitle.isNullOrBlank()) return explicitTitle.trim()
    val uri = runCatching { Uri.parse(rawUri) }.getOrNull()
    if (uri != null && rawUri.startsWith("content://", ignoreCase = true)) {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
    }
    return uri?.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Локальное видео"
}

/**
 * Определяет текущую яркость окна динамически без жёсткого деления на 255
 * (на многих OEM-экранах Settings.System.SCREEN_BRIGHTNESS лежит в диапазоне 0..4095).
 */
private fun currentWindowBrightness(activity: Activity?, context: Context): Float {
    val winBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
    if (winBrightness in 0f..1f) return winBrightness

    val floatSetting = runCatching {
        Settings.System.getFloat(context.contentResolver, "screen_brightness_float")
    }.getOrNull()
    if (floatSetting != null && floatSetting in 0f..1f) {
        return floatSetting.coerceIn(0.05f, 1f)
    }

    val maxResId = context.resources.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
    val maxBrightness = if (maxResId > 0) {
        runCatching { context.resources.getInteger(maxResId) }.getOrDefault(0)
    } else {
        0
    }
    if (maxBrightness > 0) {
        val sys = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull()
        if (sys != null && sys in 0..maxBrightness) {
            return (sys.toFloat() / maxBrightness.toFloat()).coerceIn(0.05f, 1f)
        }
    }
    return 0.5f
}

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
