package com.aninya.feature.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.player.AniNyaMpvSurface
import com.aninya.core.player.MpvPlayerEngine
import kotlinx.coroutines.delay
import java.util.Locale

private val SPEED_PRESETS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@Composable
fun PlayerScreen(
    animeId: String,
    episodeNumber: Int,
    onBack: () -> Unit,
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val engine = remember(context) { MpvPlayerEngine(context) }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playerState by engine.state.collectAsStateWithLifecycle()

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var qualityMenuExpanded by remember { mutableStateOf(false) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(animeId, episodeNumber) {
        viewModel.load(animeId, episodeNumber)
    }

    // Применяем альбомную ориентацию и полноэкранный immersive-режим на время просмотра.
    DisposableEffect(activity) {
        val window = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
            engine.release()
            activity?.requestedOrientation = prevOrientation
            if (window != null) {
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Загружаем HLS-поток в libmpv при смене серии или качества.
    LaunchedEffect(uiState.activeStream?.url) {
        val stream = uiState.activeStream ?: return@LaunchedEffect
        engine.loadStream(stream, startPositionMs = uiState.resumePositionMs)
    }

    // Периодически сохраняем прогресс просмотра в Room каждые 5 секунд.
    LaunchedEffect(uiState.currentEpisode?.number, playerState.isPlaying) {
        while (playerState.isPlaying) {
            delay(5_000L)
            viewModel.saveProgress(engine.state.value.positionMs, engine.state.value.durationMs)
        }
    }

    // Автоскрытие контролов через 4 секунды во время воспроизведения.
    LaunchedEffect(controlsVisible, playerState.isPlaying, isSeeking, qualityMenuExpanded, speedMenuExpanded) {
        if (controlsVisible && playerState.isPlaying && !isSeeking && !qualityMenuExpanded && !speedMenuExpanded) {
            delay(4_000L)
            controlsVisible = false
        }
    }

    val currentPosSec = (playerState.positionMs / 1000L).toInt()
    val openingStart = uiState.currentEpisode?.openingStartSec
    val openingEnd = uiState.currentEpisode?.openingEndSec
    val inOpening = openingStart != null && openingEnd != null &&
        openingEnd > openingStart && currentPosSec in openingStart until openingEnd

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                controlsVisible = !controlsVisible
            },
    ) {
        AniNyaMpvSurface(
            engine = engine,
            modifier = Modifier.fillMaxSize(),
        )

        if (uiState.isLoading || playerState.isBuffering) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        val err = uiState.error ?: playerState.error
        if (err != null) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xCC09090D),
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
                    Button(onClick = onBack, shape = RoundedCornerShape(999.dp)) {
                        Text("Назад")
                    }
                }
            }
        }

        // Плавающая кнопка пропуска опенинга по таймкодам AniLiberty.
        AnimatedVisibility(
            visible = inOpening && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = if (controlsVisible) 92.dp else 28.dp),
        ) {
            Surface(
                onClick = {
                    if (openingEnd != null) {
                        engine.seekTo(openingEnd * 1000L)
                    }
                },
                shape = RoundedCornerShape(999.dp),
                color = Color(0xCC1A1A26),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = null,
                        tint = AniNyaTokens.OpeningAmber,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Пропустить опенинг",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (isLocked) {
                Box(modifier = Modifier.fillMaxSize()) {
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
                    // Верхняя стеклянная панель
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(listOf(Color(0xCC09090D), Color.Transparent)),
                            )
                            .padding(horizontal = 16.dp, vertical = 12.dp),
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
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад", tint = Color.White)
                            }
                            Text(
                                text = buildString {
                                    append(uiState.anime?.titleRu ?: "AniNya")
                                    uiState.currentEpisode?.let { append(" • Серия ${it.number}") }
                                },
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            uiState.activeStream?.voiceover?.let { studio ->
                                GlassBadge(text = studio)
                            }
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
                            IconButton(onClick = { isLocked = true }) {
                                Icon(Icons.Rounded.LockOpen, contentDescription = "Заблокировать", tint = Color.White)
                            }
                        }
                    }

                    // Центральные кнопки Play/Pause и перемотки
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            onClick = { engine.seekBy(-5_000L) },
                            shape = CircleShape,
                            color = Color(0x8809090D),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Replay5,
                                contentDescription = "-5 сек",
                                tint = Color.White,
                                modifier = Modifier
                                    .padding(12.dp)
                                    .size(28.dp),
                            )
                        }
                        Surface(
                            onClick = {
                                engine.togglePlayPause()
                                viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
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
                            onClick = { engine.seekBy(10_000L) },
                            shape = CircleShape,
                            color = Color(0x8809090D),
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

                    // Нижняя панель таймлайна с янтарной зоной опенинга
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD09090D))),
                            )
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        val durationMs = playerState.durationMs.coerceAtLeast(1L)
                        val sliderValue = if (isSeeking) {
                            seekFraction
                        } else {
                            (playerState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (openingStart != null && openingEnd != null && playerState.durationMs > 0L) {
                                val totalSec = (playerState.durationMs / 1000f).coerceAtLeast(1f)
                                val startFrac = (openingStart / totalSec).coerceIn(0f, 1f)
                                val endFrac = (openingEnd / totalSec).coerceIn(startFrac, 1f)
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .padding(horizontal = 10.dp),
                                ) {
                                    drawRoundRect(
                                        color = AniNyaTokens.OpeningAmber.copy(alpha = 0.75f),
                                        topLeft = Offset(size.width * startFrac, 0f),
                                        size = Size(size.width * (endFrac - startFrac), size.height),
                                        cornerRadius = CornerRadius(4f, 4f),
                                    )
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
                                    engine.seekTo((seekFraction * durationMs).toLong())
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
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box {
                                    GlassBadge(
                                        text = String.format(Locale.US, "%.2gx", playerState.playbackSpeed),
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
                                                },
                                            )
                                        }
                                    }
                                }
                                if (uiState.hasNextEpisode) {
                                    GlassBadge(
                                        text = "След. серия",
                                        accent = true,
                                        onClick = {
                                            viewModel.saveProgress(playerState.positionMs, playerState.durationMs)
                                            viewModel.playNextEpisode()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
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
