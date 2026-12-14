package com.aninya.core.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import `is`.xyz.mpv.BaseMPVView

/**
 * Compose-поверхность для рендера видео через libmpv (BaseMPVView).
 */
@Composable
fun AniNyaMpvSurface(
    engine: MpvPlayerEngine,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            BaseMPVView(context, null).apply {
                keepScreenOn = true
                engine.attachToView(this)
            }
        },
        update = { view ->
            if (view.mpv !== engine.mpv) {
                engine.attachToView(view)
            }
        },
        onRelease = { view ->
            engine.detachFromView(view)
        },
    )
}
