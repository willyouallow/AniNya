package com.aninya.feature.player

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent

/** Keep normal D-pad navigation when controls are visible, including the timeline slider. */
@Composable
internal fun Modifier.playerRemoteControls(
    visible: Boolean,
    locked: Boolean,
    enabled: Boolean,
    onInteraction: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (direction: Int) -> Unit,
    onSkip: (direction: Int) -> Unit,
): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(visible, enabled) {
        if (enabled && !visible) focus.requestFocus()
    }
    return this
        .onPreviewKeyEvent { key ->
            val event = key.nativeKeyEvent
            if (!enabled || event.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
            val code = event.keyCode
            if (code !in remoteKeys) return@onPreviewKeyEvent false
            onInteraction()
            if (locked) return@onPreviewKeyEvent !visible
            when (code) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (visible) return@onPreviewKeyEvent false
                    if (event.repeatCount == 0) onTogglePlay()
                }
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                    if (event.repeatCount == 0) onTogglePlay()
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (visible) return@onPreviewKeyEvent false
                    onSeek(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> onSeek(-1)
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> onSeek(1)
                KeyEvent.KEYCODE_MEDIA_NEXT -> if (event.repeatCount == 0) onSkip(1)
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (event.repeatCount == 0) onSkip(-1)
                else -> return@onPreviewKeyEvent false
            }
            true
        }
        .focusRequester(focus)
        .focusable(enabled = enabled)
}

private val remoteKeys = setOf(
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE,
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
    KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
)
