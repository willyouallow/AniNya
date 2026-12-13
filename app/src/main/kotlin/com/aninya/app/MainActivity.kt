package com.aninya.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aninya.core.designsystem.theme.AniNyaTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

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
                    libraryItemsFlow = viewModel::observeLibrary,
                    onSelectDoh = viewModel::selectDoh,
                    onSaveProxy = viewModel::saveProxy,
                    onToggleOled = viewModel::toggleOled,
                    onToggleDynamicPoster = viewModel::toggleDynamicPoster,
                    onSelectAnime4k = viewModel::selectAnime4k,
                    onProbeMirrors = viewModel::probeMirrors,
                )
            }
        }
    }
}
