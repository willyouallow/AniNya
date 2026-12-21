package com.aninya.core.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build

/**
 * Управляет системной MediaSession (кнопки Bluetooth-гарнитуры, lockscreen),
 * аудиофокусом (AudioFocusRequest) и автопаузой при отключении наушников (ACTION_AUDIO_BECOMING_NOISY).
 */
class PlayerMediaSessionController(
    context: Context,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onDuckChanged: (Boolean) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mediaSession = MediaSession(appContext, "AniNyaPlayerSession")

    @Volatile
    private var noisyReceiverRegistered = false

    @Volatile
    private var released = false

    @Volatile
    private var hasAudioFocus = false

    @Volatile
    private var isCurrentlyPlaying = false

    @Volatile
    private var wasPlayingBeforeFocusLoss = false

    @Volatile
    private var pausedByTransientLoss = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pausedByTransientLoss = false
                wasPlayingBeforeFocusLoss = false
                onPause()
            }
        }
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                pausedByTransientLoss = false
                wasPlayingBeforeFocusLoss = false
                onDuckChanged(false)
                onPause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                wasPlayingBeforeFocusLoss = isCurrentlyPlaying
                if (wasPlayingBeforeFocusLoss) {
                    pausedByTransientLoss = true
                    onDuckChanged(false)
                    onPause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                onDuckChanged(true)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                onDuckChanged(false)
                if (pausedByTransientLoss && wasPlayingBeforeFocusLoss) {
                    pausedByTransientLoss = false
                    wasPlayingBeforeFocusLoss = false
                    if (!mediaSession.isActive && !released) {
                        mediaSession.isActive = true
                    }
                    onPlay()
                } else {
                    pausedByTransientLoss = false
                    wasPlayingBeforeFocusLoss = false
                }
            }
        }
    }

    private val audioFocusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build(),
        )
        .setAcceptsDelayedFocusGain(false)
        .setOnAudioFocusChangeListener(audioFocusListener)
        .build()

    init {
        mediaSession.setCallback(
            object : MediaSession.Callback() {
                override fun onPlay() {
                    if (released) return
                    if (!requestAudioFocus()) return
                    pausedByTransientLoss = false
                    wasPlayingBeforeFocusLoss = false
                    mediaSession.isActive = true
                    this@PlayerMediaSessionController.onPlay()
                }

                override fun onPause() {
                    pausedByTransientLoss = false
                    wasPlayingBeforeFocusLoss = false
                    this@PlayerMediaSessionController.onPause()
                }

                override fun onSeekTo(pos: Long) {
                    this@PlayerMediaSessionController.onSeekTo(pos)
                }

                override fun onSkipToNext() {
                    this@PlayerMediaSessionController.onNext()
                }

                override fun onSkipToPrevious() {
                    this@PlayerMediaSessionController.onPrevious()
                }
            },
        )
        registerNoisyReceiver()
    }

    fun requestAudioFocus(): Boolean {
        if (released) return false
        if (hasAudioFocus) {
            if (!mediaSession.isActive) mediaSession.isActive = true
            return true
        }
        val granted = audioManager.requestAudioFocus(audioFocusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        hasAudioFocus = granted
        if (granted && !mediaSession.isActive) {
            mediaSession.isActive = true
        }
        return granted
    }

    fun abandonAudioFocus(force: Boolean = false) {
        // Не освобождаем AudioFocus во время временной потери (звонок/уведомление),
        // иначе система не доставит AUDIOFOCUS_GAIN для автовозобновления!
        if (!force && pausedByTransientLoss) return
        if (!hasAudioFocus && !force) return
        hasAudioFocus = false
        pausedByTransientLoss = false
        wasPlayingBeforeFocusLoss = false
        onDuckChanged(false)
        runCatching { audioManager.abandonAudioFocusRequest(audioFocusRequest) }
    }

    fun onPlaybackStateChanged(isPlaying: Boolean) {
        if (released) return
        isCurrentlyPlaying = isPlaying
        if (isPlaying) {
            pausedByTransientLoss = false
            wasPlayingBeforeFocusLoss = false
            if (!requestAudioFocus()) {
                onPause()
            }
        } else {
            abandonAudioFocus(force = false)
        }
    }

    fun updateMetadata(title: String, subtitle: String, durationMs: Long) {
        if (released) return
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs.coerceAtLeast(0L))
            .build()
        mediaSession.setMetadata(metadata)
    }

    fun updatePlaybackState(
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        speed: Float,
        hasNext: Boolean,
        hasPrevious: Boolean = true,
    ) {
        if (released) return
        isCurrentlyPlaying = isPlaying
        if (isPlaying && !mediaSession.isActive) {
            mediaSession.isActive = true
        }
        val state = when {
            isBuffering -> PlaybackState.STATE_BUFFERING
            isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        var actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SEEK_TO
        if (hasPrevious) {
            actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        }
        if (hasNext) {
            actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        }
        val playbackState = PlaybackState.Builder()
            .setActions(actions)
            .setState(state, positionMs.coerceAtLeast(0L), if (isPlaying) speed else 0f)
            .build()
        mediaSession.setPlaybackState(playbackState)
    }

    fun release() {
        if (released) return
        released = true
        pausedByTransientLoss = false
        wasPlayingBeforeFocusLoss = false
        unregisterNoisyReceiver()
        runCatching { audioManager.abandonAudioFocusRequest(audioFocusRequest) }
        runCatching {
            mediaSession.isActive = false
            mediaSession.release()
        }
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        runCatching {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(becomingNoisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appContext.registerReceiver(becomingNoisyReceiver, filter)
            }
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        noisyReceiverRegistered = false
        runCatching { appContext.unregisterReceiver(becomingNoisyReceiver) }
    }
}
