package com.aninya.app

import android.app.KeyguardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.aninya.app.widget.AniNyaWidgetProvider
import com.aninya.core.designsystem.component.AniNyaBrandLogo
import com.aninya.core.designsystem.theme.AniNyaTheme
import com.aninya.core.designsystem.theme.resolveIsDarkTheme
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

data class PendingLocalVideo(
    val uri: String,
    val title: String,
)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var downloadRepository: DownloadRepository

    private var isInPipMode by mutableStateOf(false)
    private var pendingTrackerAuth by mutableStateOf<PendingTrackerAuth?>(null)
    private var pendingWatchLink by mutableStateOf<PendingWatchDeepLink?>(null)
    private var pendingAnimeDetailsId by mutableStateOf<String?>(null)
    private var pendingLocalVideo by mutableStateOf<PendingLocalVideo?>(null)
    private var pendingShareImageUri by mutableStateOf<String?>(null)
    private var pendingRepoUrl by mutableStateOf<String?>(null)
    private var pendingMagnetUrl by mutableStateOf<String?>(null)
    private var pendingShortcutAction by mutableStateOf<String?>(null)
    private var userLeaveHintAction: (() -> Unit)? = null

    private var isAppUnlocked by mutableStateOf(false)
    private var hasInitializedAppLock by mutableStateOf(false)
    private var currentAppLockEnabled: Boolean = false
    private var isAuthPromptInProgress: Boolean = false
    private var hasAutoPromptedCurrentLock by mutableStateOf(false)

    private val deviceCredentialLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        isAuthPromptInProgress = false
        if (result.resultCode == RESULT_OK) {
            isAppUnlocked = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Обрабатываем стартовый диплинк только при первом создании Activity (без повторов после пересоздания).
        if (savedInstanceState == null) {
            handleIncomingDeepLink(intent)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val viewModel: AppShellViewModel = hiltViewModel()
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val prefs = state.userPreferences
            val isDarkTheme = resolveIsDarkTheme(prefs.themeMode)

            LaunchedEffect(isDarkTheme) {
                if (isDarkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    )
                }
            }

            // Динамически применяем или снимаем FLAG_SECURE при изменении настройки скрытия экрана в Недавних.
            LaunchedEffect(prefs.hideRecentPreview) {
                if (prefs.hideRecentPreview) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            // Инициализируем и синхронизируем состояние App Lock.
            LaunchedEffect(state.isPreferencesLoaded, prefs.appLockEnabled) {
                if (!state.isPreferencesLoaded) return@LaunchedEffect
                currentAppLockEnabled = prefs.appLockEnabled
                if (!hasInitializedAppLock) {
                    hasInitializedAppLock = true
                    isAppUnlocked = !prefs.appLockEnabled
                } else if (!prefs.appLockEnabled) {
                    isAppUnlocked = true
                }
            }

            val needsUnlock = state.isPreferencesLoaded && prefs.appLockEnabled && !isAppUnlocked

            LaunchedEffect(needsUnlock) {
                if (needsUnlock && !hasAutoPromptedCurrentLock) {
                    hasAutoPromptedCurrentLock = true
                    launchDeviceCredentialAuth()
                }
            }

            AniNyaTheme(
                oledDarkMode = prefs.oledDarkMode,
                trueAmoledBlack = prefs.trueAmoledBlack,
                palette = prefs.themePalette,
                themeMode = prefs.themeMode,
                dynamicSystemColor = prefs.dynamicSystemColor,
            ) {
                if (needsUnlock) {
                    AppLockGateScreen(
                        onUnlockClick = { launchDeviceCredentialAuth() },
                    )
                } else {
                    AniNyaShell(
                        state = state,
                        isInPictureInPicture = isInPipMode,
                        pendingTrackerAuth = pendingTrackerAuth,
                        onConsumeTrackerAuth = { pendingTrackerAuth = null },
                        pendingWatchLink = pendingWatchLink,
                        onConsumeWatchLink = { pendingWatchLink = null },
                        pendingAnimeDetailsId = pendingAnimeDetailsId,
                        onConsumeAnimeDetailsId = { pendingAnimeDetailsId = null },
                        pendingLocalVideo = pendingLocalVideo,
                        onConsumeLocalVideo = { pendingLocalVideo = null },
                        pendingShareImageUri = pendingShareImageUri,
                        onConsumeShareImageUri = { pendingShareImageUri = null },
                        pendingRepoUrl = pendingRepoUrl,
                        onConsumeRepoUrl = { pendingRepoUrl = null },
                        pendingMagnetUrl = pendingMagnetUrl,
                        onConsumeMagnetUrl = { pendingMagnetUrl = null },
                        pendingShortcutAction = pendingShortcutAction,
                        onConsumeShortcutAction = { pendingShortcutAction = null },
                        onRegisterUserLeaveHint = { callback -> userLeaveHintAction = callback },
                        onSelectDoh = viewModel::selectDoh,
                        onSaveProxy = viewModel::saveProxy,
                        onToggleOled = viewModel::toggleOled,
                        onToggleTrueAmoledBlack = viewModel::toggleTrueAmoledBlack,
                        onSelectThemePalette = viewModel::selectThemePalette,
                        onSelectThemeMode = viewModel::selectThemeMode,
                        onToggleDynamicSystemColor = viewModel::toggleDynamicSystemColor,
                        onToggleDynamicPoster = viewModel::toggleDynamicPoster,
                        onSelectAnime4k = viewModel::selectAnime4k,
                        onSelectHwDecMode = viewModel::selectHwDecMode,
                        onToggleAutoNextEpisode = viewModel::toggleAutoNextEpisode,
                        onSetAutoNextCountdownSec = viewModel::setAutoNextCountdownSec,
                        onSetDoubleTapSeekSec = viewModel::setDoubleTapSeekSec,
                        onSetHoldPlaybackSpeed = viewModel::setHoldPlaybackSpeed,
                        onToggleOfflineMode = viewModel::toggleOfflineMode,
                        onToggleDeband = viewModel::toggleDeband,
                        onSetAudioBoostPercent = viewModel::setAudioBoostPercent,
                        onToggleNightAudioMode = viewModel::toggleNightAudioMode,
                        onToggleBackgroundAudio = viewModel::toggleBackgroundAudio,
                        onToggleHideFillers = viewModel::toggleHideFillers,
                        onToggleAutoSkipOpening = viewModel::toggleAutoSkipOpening,
                        onToggleAutoSkipEnding = viewModel::toggleAutoSkipEnding,
                        onToggleAntiSpoiler = viewModel::toggleAntiSpoiler,
                        onSetWatchedThreshold = viewModel::setWatchedThreshold,
                        onToggleIncognitoMode = viewModel::toggleIncognitoMode,
                        onToggleAppLock = viewModel::toggleAppLock,
                        onToggleHideRecentPreview = viewModel::toggleHideRecentPreview,
                        onOpenExternalAnime = viewModel::openExternalAnime,
                        onProbeMirrors = viewModel::probeMirrors,
                        onCheckForUpdates = viewModel::checkForAppUpdates,
                        onInstallUpdate = viewModel::installAvailableUpdate,
                        onCancelUpdateDownload = viewModel::cancelUpdateDownload,
                        onDismissUpdateDialog = viewModel::dismissUpdateDialog,
                        onCompleteOnboarding = viewModel::completeOnboarding,
                        onReopenOnboarding = viewModel::reopenOnboarding,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AniNyaWidgetProvider.requestUpdate(this)
    }

    override fun onStop() {
        super.onStop()
        if (currentAppLockEnabled && !isChangingConfigurations && !isInPipMode && !isAuthPromptInProgress) {
            isAppUnlocked = false
            hasAutoPromptedCurrentLock = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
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

    private fun launchDeviceCredentialAuth() {
        if (isAuthPromptInProgress) return
        val keyguardManager = getSystemService(KeyguardManager::class.java)
        // Мягкий фоллбэк: если на устройстве не настроен PIN/ключ/биометрия, не запираем пользователя.
        if (keyguardManager == null || !keyguardManager.isDeviceSecure) {
            isAppUnlocked = true
            return
        }
        @Suppress("DEPRECATION")
        val confirmIntent = keyguardManager.createConfirmDeviceCredentialIntent(
            "Блокировка AniNya",
            "Подтвердите PIN, графический ключ или биометрию",
        )
        if (confirmIntent == null) {
            isAppUnlocked = true
            return
        }
        isAuthPromptInProgress = true
        runCatching {
            deviceCredentialLauncher.launch(confirmIntent)
        }.onFailure {
            isAuthPromptInProgress = false
            isAppUnlocked = true
        }
    }

    private fun handleIncomingDeepLink(intent: Intent?) {
        if (intent == null) return

        // 1. Поделиться изображением для поиска по кадру (trace.moe)
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            if (streamUri != null) {
                pendingShareImageUri = streamUri.toString()
                return
            }
        }

        val uri = intent.data ?: return
        val scheme = uri.scheme?.lowercase().orEmpty()

        // 2. Открытие локального видео (MKV/MP4/WebM) через libmpv + Anime4K
        if (intent.action == Intent.ACTION_VIEW && (scheme == "content" || scheme == "file")) {
            val mimeType = intent.type
                ?: runCatching { contentResolver.getType(uri) }.getOrNull()
            if (mimeType?.startsWith("video/", ignoreCase = true) == true || isLikelyVideoUri(uri)) {
                val title = resolveDisplayFileName(uri)
                pendingLocalVideo = PendingLocalVideo(uri = uri.toString(), title = title)
                return
            }
        }

        // 3. Открытие magnet-ссылки в TorrServe
        if (scheme == "magnet") {
            val rawMagnet = uri.toString().trim()
            if (rawMagnet.isNotBlank()) {
                pendingMagnetUrl = rawMagnet
            }
            return
        }

        // 4. 1-Click добавление репозитория расширений (только full flavor)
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
            "shortcut" -> {
                val target = uri.path?.trim('/')?.lowercase().orEmpty()
                if (target.isNotBlank()) {
                    pendingShortcutAction = target
                }
            }
            "anime" -> {
                val decodedId = uri.path?.trim('/')
                    ?.takeIf { it.isNotBlank() }
                    ?.let { Uri.decode(it) }
                    ?: uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("animeId")?.takeIf { it.isNotBlank() }
                if (!decodedId.isNullOrBlank()) {
                    pendingAnimeDetailsId = decodedId
                }
            }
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

    private fun isLikelyVideoUri(uri: Uri): Boolean {
        val last = uri.lastPathSegment?.lowercase().orEmpty()
        return VIDEO_EXTENSIONS.any { last.endsWith(it) }
    }

    private fun resolveDisplayFileName(uri: Uri): String {
        if (uri.scheme.equals("content", ignoreCase = true)) {
            val queried = runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                }
            }.getOrNull()
            if (!queried.isNullOrBlank()) return queried
        }
        return uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }
            ?: "Локальное видео"
    }

    companion object {
        private val VIDEO_EXTENSIONS = listOf(".mkv", ".mp4", ".webm", ".mov", ".avi", ".ts", ".m4v")
    }
}

@Composable
private fun AppLockGateScreen(
    onUnlockClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AniNyaBrandLogo()
            Spacer(Modifier.height(28.dp))
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(34.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = "AniNya заблокирована",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Подтвердите PIN, графический ключ или биометрию, чтобы продолжить",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onUnlockClick,
                shape = RoundedCornerShape(999.dp),
            ) {
                Text("Разблокировать")
            }
        }
    }
}
