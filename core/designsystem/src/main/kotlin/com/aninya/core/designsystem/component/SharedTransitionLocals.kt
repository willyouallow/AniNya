package com.aninya.core.designsystem.component

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalAniNyaSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

val LocalAniNyaAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Безопасный модификатор Shared Element Transition для постеров аниме между экранами.
 * Если экран отрендерен внутри `SharedTransitionLayout`, постер плавно перелетает в карточку тайтла.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.aninyaSharedPoster(animeId: String): Modifier {
    val sharedScope = LocalAniNyaSharedTransitionScope.current ?: return this
    val animatedScope = LocalAniNyaAnimatedVisibilityScope.current ?: return this
    return with(sharedScope) {
        this@aninyaSharedPoster.sharedElement(
            sharedContentState = rememberSharedContentState(key = "anime_poster_$animeId"),
            animatedVisibilityScope = animatedScope,
        )
    }
}
