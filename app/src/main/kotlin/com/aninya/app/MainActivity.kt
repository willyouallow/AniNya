package com.aninya.app

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aninya.core.designsystem.theme.AniNyaTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private var isInPipMode by mutableStateOf(false)
    private var userLeaveHintAction: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val viewModel: AppShellViewModel = hiltViewModel()
            val state by viewModel.uiState.collectAsStateWithLifecycle()

            AniNyaTheme(oledDarkMode = state.userPreferences.oledDarkMode) {
                AniNyaShell(
                    state = state,
                    isInPictureInPicture = isInPipMode,
                    onRegisterUserLeaveHint = { callback -> userLeaveHintAction = callback },
                    libraryItemsFlow = viewModel::observeLibrary,
                    onSelectDoh = viewModel::selectDoh,
                    onSaveProxy = viewModel::saveProxy,
                    onToggleOled = viewModel::toggleOled,
                    onToggleDynamicPoster = viewModel::toggleDynamicPoster,
                    onSelectAnime4k = viewModel::selectAnime4k,
                    onToggleAutoSkipOpening = viewModel::toggleAutoSkipOpening,
                    onToggleAutoSkipEnding = viewModel::toggleAutoSkipEnding,
                    onProbeMirrors = viewModel::probeMirrors,
                )
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        userLeaveHintAction?.invoke()
    }
}
