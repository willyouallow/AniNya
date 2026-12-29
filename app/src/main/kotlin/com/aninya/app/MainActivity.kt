package com.aninya.app

import com.aninya.core.common.R as TextRes
import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.aninya.core.common.LocalProfile
import com.aninya.core.model.episodeLabel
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
    lateinit var downloadRepository: javax.inject.Provider<DownloadRepository>

    @Inject
    lateinit var profiles: com.aninya.core.common.LocalProfiles

    @Inject
    lateinit var oauthSessions: com.aninya.data.tracker.OAuthSessions

    @Inject
    lateinit var profile: LocalProfile

    private var pendingDownload by mutableStateOf<PendingWatchDeepLink?>(null)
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
            androidx.compose.runtime.LaunchedEffect(viewModel) {
                viewModel.networkSaveErrors.collect {
                    android.widget.Toast.makeText(
                        this@MainActivity, TextRes.string.network_save_failed, android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }

            AniNyaTheme(oledDarkMode = state.userPreferences.oledDarkMode) {
                pendingDownload?.let { request ->
                    AlertDialog(
                        onDismissRequest = { pendingDownload = null },
                        title = { Text(getString(TextRes.string.aninya_download_episode, request.episodeNumber.episodeLabel())) },
                        text = { Text("${request.animeId} · ${request.voiceover} · ${profile.name}") },
                        confirmButton = {
                            TextButton(onClick = {
                                pendingDownload = null
                                lifecycleScope.launch {
                                    val repository = profiles.forProfile(profile.id) { downloadRepository.get() }
                                        ?: return@launch
                                    repository.resumeDownload(
                                        request.animeId, request.episodeNumber, request.providerId,
                                        request.voiceover ?: "AniLiberty",
                                    )
                                }
                            }) { Text(getString(TextRes.string.aninya_download)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingDownload = null }) { Text(getString(TextRes.string.aninya_cancel)) }
                        },
                    )
                }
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
        if (scheme != "aninya" || !uri.isHierarchical) return
        if (uri.host == "watch" || uri.host == "download") {
            val owner = uri.getQueryParameter("profile")
            if (owner != null && owner != profile.id) {
                android.widget.Toast.makeText(this, getString(TextRes.string.aninya_this_notification_belongs_to_another_profile), android.widget.Toast.LENGTH_SHORT).show()
                return
            }
        }
        when (uri.host) {
            "auth" -> {
                if (intent.action != Intent.ACTION_VIEW || uri.encodedAuthority != "auth") return
                val tracker = when (uri.encodedPath) {
                    "/anilist" -> "anilist"
                    "/shikimori" -> "shikimori"
                    "/mal" -> "mal"
                    else -> return
                }
                val params = if (tracker == "anilist" && !uri.encodedFragment.isNullOrBlank()) {
                    uri.buildUpon().encodedQuery(uri.encodedFragment).fragment(null).build()
                } else uri
                val state = params.getQueryParameters("state").singleOrNull() ?: return
                val field = if (tracker == "anilist") "access_token" else "code"
                val payload = params.getQueryParameters(field).singleOrNull()?.takeIf { it.isNotBlank() } ?: return
                val client = oauthSessions.consume(tracker, state) ?: return
                pendingTrackerAuth = PendingTrackerAuth(tracker, payload, client.id, client.secret)
                setIntent(Intent(this, MainActivity::class.java))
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
                pendingDownload = PendingWatchDeepLink(animeId, ep, provider, voice)
                setIntent(Intent(this, MainActivity::class.java))
            }
        }
    }
}
