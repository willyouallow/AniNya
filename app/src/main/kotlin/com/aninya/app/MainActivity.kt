package com.aninya.app

import android.content.Intent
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
import androidx.lifecycle.lifecycleScope
import com.aninya.core.designsystem.theme.AniNyaTheme
import com.aninya.data.download.DownloadRepository
import com.aninya.feature.library.PendingTrackerAuth
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PendingWatchDeepLink(
    val animeId: String,
    val episodeNumber: Int,
    val providerId: String,
    val voiceover: String?,
    val roomCode: String? = null,
)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var downloadRepository: DownloadRepository

    private var isInPipMode by mutableStateOf(false)
    private var pendingTrackerAuth by mutableStateOf<PendingTrackerAuth?>(null)
    private var pendingWatchLink by mutableStateOf<PendingWatchDeepLink?>(null)
    private var pendingShareImageUri by mutableStateOf<String?>(null)
    private var pendingRepoUrl by mutableStateOf<String?>(null)
    private var userLeaveHintAction: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingDeepLink(intent)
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
                    pendingTrackerAuth = pendingTrackerAuth,
                    onConsumeTrackerAuth = { pendingTrackerAuth = null },
                    pendingWatchLink = pendingWatchLink,
                    onConsumeWatchLink = { pendingWatchLink = null },
                    pendingShareImageUri = pendingShareImageUri,
                    onConsumeShareImageUri = { pendingShareImageUri = null },
                    pendingRepoUrl = pendingRepoUrl,
                    onConsumeRepoUrl = { pendingRepoUrl = null },
                    onRegisterUserLeaveHint = { callback -> userLeaveHintAction = callback },
                    onSelectDoh = viewModel::selectDoh,
                    onSaveProxy = viewModel::saveProxy,
                    onToggleOled = viewModel::toggleOled,
                    onToggleDynamicPoster = viewModel::toggleDynamicPoster,
                    onSelectAnime4k = viewModel::selectAnime4k,
                    onToggleAutoSkipOpening = viewModel::toggleAutoSkipOpening,
                    onToggleAutoSkipEnding = viewModel::toggleAutoSkipEnding,
                    onToggleAntiSpoiler = viewModel::toggleAntiSpoiler,
                    onSetWatchedThreshold = viewModel::setWatchedThreshold,
                    onProbeMirrors = viewModel::probeMirrors,
                    onCheckForUpdates = viewModel::checkForAppUpdates,
                    onInstallUpdate = viewModel::installAvailableUpdate,
                    onCompleteOnboarding = viewModel::completeOnboarding,
                    onReopenOnboarding = viewModel::reopenOnboarding,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingDeepLink(intent)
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

    private fun handleIncomingDeepLink(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            @Suppress("DEPRECATION")
            val streamUri = intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
            if (streamUri != null) {
                pendingShareImageUri = streamUri.toString()
                return
            }
        }
        val uri = intent.data ?: return
        val scheme = uri.scheme?.lowercase().orEmpty()
        if ((scheme == "aniyomi" || scheme == "tachiyomi" || scheme == "aninya") && uri.host == "add-repo") {
            if (BuildConfig.HAS_EXTENSIONS) {
                val repoUrl = uri.getQueryParameter("url")?.trim()
                if (!repoUrl.isNullOrBlank()) {
                    pendingRepoUrl = repoUrl
                }
            }
            return
        }
        if (scheme != "aninya") return
        when (uri.host) {
            "auth" -> {
                val path = uri.path.orEmpty().lowercase()
                when {
                    path.startsWith("/anilist") -> {
                        val tokenPayload = uri.fragment?.takeIf { it.isNotBlank() }
                            ?: uri.getQueryParameter("access_token")
                            ?: uri.toString()
                        if (tokenPayload.isNotBlank()) {
                            pendingTrackerAuth = PendingTrackerAuth(tracker = "anilist", codeOrToken = tokenPayload)
                        }
                    }
                    path.startsWith("/mal") -> {
                        uri.getQueryParameter("code")?.takeIf { it.isNotBlank() }?.let { code ->
                            pendingTrackerAuth = PendingTrackerAuth(tracker = "mal", codeOrToken = code)
                        }
                    }
                    else -> {
                        uri.getQueryParameter("code")?.takeIf { it.isNotBlank() }?.let { code ->
                            pendingTrackerAuth = PendingTrackerAuth(tracker = "shikimori", codeOrToken = code)
                        }
                    }
                }
            }
            "watch" -> {
                val animeId = uri.getQueryParameter("animeId") ?: return
                val ep = uri.getQueryParameter("ep")?.toIntOrNull() ?: 1
                val provider = uri.getQueryParameter("provider") ?: "aniliberty"
                val voice = uri.getQueryParameter("voiceover") ?: uri.getQueryParameter("voice")
                pendingWatchLink = PendingWatchDeepLink(animeId, ep, provider, voice)
            }
            "room" -> {
                val roomCode = uri.path?.trim('/')?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("code")
                    ?: return
                val animeId = uri.getQueryParameter("animeId") ?: return
                val ep = uri.getQueryParameter("ep")?.toIntOrNull() ?: 1
                val provider = uri.getQueryParameter("provider") ?: "aniliberty"
                val voice = uri.getQueryParameter("voiceover") ?: uri.getQueryParameter("voice")
                pendingWatchLink = PendingWatchDeepLink(animeId, ep, provider, voice, roomCode = roomCode)
            }
            "download" -> {
                val animeId = uri.getQueryParameter("animeId") ?: return
                val ep = uri.getQueryParameter("ep")?.toIntOrNull() ?: 1
                val provider = uri.getQueryParameter("provider") ?: "aniliberty"
                val voice = uri.getQueryParameter("voiceover") ?: uri.getQueryParameter("voice") ?: "AniLiberty"
                lifecycleScope.launch {
                    downloadRepository.resumeDownload(animeId, ep, provider, voice)
                }
            }
        }
    }
}
