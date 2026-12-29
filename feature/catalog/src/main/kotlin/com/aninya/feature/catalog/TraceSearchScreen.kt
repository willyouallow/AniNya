package com.aninya.feature.catalog

import com.aninya.core.common.R as TextRes
import com.aninya.core.model.episodeLabel
import com.aninya.core.common.appText
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.data.catalog.TraceMoeClient
import com.aninya.data.catalog.TraceMoeMatch
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import kotlin.math.max

data class TraceSearchUiState(
    val selectedImageUri: String? = null,
    val isSearching: Boolean = false,
    val matches: List<TraceMoeMatch> = emptyList(),
    val error: String? = null,
)

@HiltViewModel
class TraceSearchViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val traceMoeClient: TraceMoeClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TraceSearchUiState())
    val uiState: StateFlow<TraceSearchUiState> = _uiState.asStateFlow()

    private var lastProcessedUri: String? = null

    fun searchFromUri(uriString: String, force: Boolean = false) {
        if (uriString.isBlank()) return
        if (!force && uriString == lastProcessedUri && (_uiState.value.isSearching || _uiState.value.matches.isNotEmpty())) {
            return
        }
        lastProcessedUri = uriString
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    selectedImageUri = uriString,
                    isSearching = true,
                    error = null,
                    matches = emptyList(),
                )
            }
            val jpegBytes = withContext(ioDispatcher) {
                runCatching { decodeAndCompressJpeg(Uri.parse(uriString)) }.getOrNull()
            }
            if (jpegBytes == null || jpegBytes.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        error = appText(TextRes.string.aninya_could_not_read_the_image_choose_a),
                    )
                }
                return@launch
            }
            when (val res = traceMoeClient.searchByImage(jpegBytes, "image/jpeg")) {
                is AppResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isSearching = false,
                            matches = res.data,
                            error = if (res.data.isEmpty()) appText(TextRes.string.aninya_no_matches_try_a_sharper_screenshot_without) else null,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(isSearching = false, error = res.error.message)
                    }
                }
            }
        }
    }

    fun retryLastSearch() {
        val uri = _uiState.value.selectedImageUri ?: lastProcessedUri ?: return
        searchFromUri(uri, force = true)
    }

    private fun decodeAndCompressJpeg(uri: Uri): ByteArray {
        val resolver = context.contentResolver
        // Читаем поток один раз в память — это позволяет прочитать EXIF-ориентацию и декодировать кадр без повторного открытия URI.
        val rawBytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot read image stream")
        if (rawBytes.isEmpty()) error("Empty image stream")

        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(rawBytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)

        val maxSide = 1024
        val longest = max(boundsOpts.outWidth, boundsOpts.outHeight).coerceAtLeast(1)
        var sample = 1
        while (longest / sample > maxSide * 2) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: error("Cannot decode image")

        val oriented = applyExifOrientation(decoded, orientation)

        val scaled = if (max(oriented.width, oriented.height) > maxSide) {
            val ratio = maxSide.toFloat() / max(oriented.width, oriented.height).toFloat()
            val nw = (oriented.width * ratio).toInt().coerceAtLeast(1)
            val nh = (oriented.height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(oriented, nw, nh, true).also {
                if (it !== oriented) oriented.recycle()
            }
        } else {
            oriented
        }

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 86, out)
        scaled.recycle()
        return out.toByteArray()
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) bitmap.recycle()
        return transformed
    }
}

@Composable
fun TraceSearchScreen(
    initialImageUri: String? = null,
    onBack: () -> Unit,
    onOpenAnime: (String) -> Unit,
    onWatchEpisode: (animeId: String, episodeNumber: Int, initialPositionMs: Long) -> Unit,
    onSearchInCatalog: ((String) -> Unit)? = null,
    viewModel: TraceSearchViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(initialImageUri) {
        if (!initialImageUri.isNullOrBlank()) {
            viewModel.searchFromUri(initialImageUri)
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.searchFromUri(uri.toString())
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = uiStrings.getString(TextRes.string.aninya_back))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_search_by_screenshot),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_trace_moe_find_the_title_episode_and),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item(key = "upload_card") {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!state.selectedImageUri.isNullOrBlank()) {
                            AsyncImage(
                                model = state.selectedImageUri,
                                contentDescription = uiStrings.getString(TextRes.string.aninya_selected_frame),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(190.dp)
                                    .clip(RoundedCornerShape(16.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(16.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ImageSearch,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(42.dp),
                                    )
                                    Text(
                                        text = uiStrings.getString(TextRes.string.aninya_choose_a_screenshot_from_your_gallery),
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    )
                                    Text(
                                        text = uiStrings.getString(TextRes.string.aninya_you_can_also_share_an_image_with),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            enabled = !state.isSearching,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.ImageSearch, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (state.selectedImageUri == null) uiStrings.getString(TextRes.string.aninya_choose_screenshot) else uiStrings.getString(TextRes.string.aninya_choose_another_frame))
                        }
                    }
                }
            }

            if (state.isSearching) {
                item(key = "loading") {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 3.dp)
                            Column {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_looking_for_an_exact_match),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                )
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_comparing_scenes_and_fetching_russian_titles),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            state.error?.let { err ->
                item(key = "error") {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = err,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (!state.selectedImageUri.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = viewModel::retryLastSearch,
                                    enabled = !state.isSearching,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Повторить поиск")
                                }
                            }
                        }
                    }
                }
            }

            if (state.matches.isNotEmpty()) {
                item(key = "results_title") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_matches, state.matches.size),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                }

                items(state.matches, key = { "${it.anilistId}_${it.episode}_${it.fromSec}" }) { match ->
                    TraceMatchCard(
                        match = match,
                        onOpenAnime = { match.animeId?.let(onOpenAnime) },
                        onWatchEpisode = {
                            val id = match.animeId ?: return@TraceMatchCard
                            val ep = match.episode ?: 1
                            val startMs = (match.fromSec * 1000.0).toLong().coerceAtLeast(0L)
                            onWatchEpisode(id, ep, startMs)
                        },
                        onSearchInCatalog = onSearchInCatalog?.let { cb ->
                            { cb(match.title) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TraceMatchCard(
    match: TraceMoeMatch,
    onOpenAnime: () -> Unit,
    onWatchEpisode: () -> Unit,
    onSearchInCatalog: (() -> Unit)? = null,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val badgeColor = when {
        match.similarityPercent >= 90 -> Color(0xFF1B8A5A)
        match.similarityPercent >= 80 -> Color(0xFFB57C00)
        else -> MaterialTheme.colorScheme.secondary
    }

    Card(
        onClick = {
            if (match.animeId != null) onOpenAnime()
            else onSearchInCatalog?.invoke()
        },
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .width(126.dp)
                        .aspectRatio(16f / 10f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    AsyncImage(
                        model = match.previewImageUrl ?: match.posterUrl,
                        contentDescription = match.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Surface(
                        color = badgeColor,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp),
                    ) {
                        Text(
                            text = "${match.similarityPercent}%",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = match.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val epLabel = match.episode?.let { uiStrings.getString(TextRes.string.aninya_episode_386, it.episodeLabel()) } ?: uiStrings.getString(TextRes.string.aninya_movie_ova)
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_timestamp, epLabel, match.timecodeFormatted),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    val nativeTitle = match.titleNative
                    if (!nativeTitle.isNullOrBlank()) {
                        Text(
                            text = nativeTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (match.animeId != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onOpenAnime,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(uiStrings.getString(TextRes.string.aninya_details))
                    }
                    Button(
                        onClick = onWatchEpisode,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(match.episode?.let { uiStrings.getString(TextRes.string.aninya_episode_386, it.episodeLabel()) } ?: uiStrings.getString(TextRes.string.aninya_watch))
                    }
                }
            } else if (onSearchInCatalog != null) {
                FilledTonalButton(
                    onClick = onSearchInCatalog,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Найти в каталоге")
                }
            }
        }
    }
}
