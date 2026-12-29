package com.aninya.app

import com.aninya.core.common.R as TextRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.UserPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PlaybackSettingsViewModel @Inject constructor(private val settings: SettingsRepository) : ViewModel() {
    fun update(transform: (UserPreferences) -> UserPreferences) {
        viewModelScope.launch { settings.updateUserPreferences(transform) }
    }
}

@Composable
internal fun AdvancedPlaybackSettings(prefs: UserPreferences, model: PlaybackSettingsViewModel = hiltViewModel()) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Text(uiStrings.getString(TextRes.string.aninya_hide_player_controls_after))
    TimeOptions(listOf(2, 4, 6, 10, 20), prefs.controlsTimeoutSeconds) { timeout ->
        model.update { it.copy(controlsTimeoutSeconds = timeout) }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TimeOptions(values: List<Int>, selected: Int, update: (Int) -> Unit) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { seconds ->
            FilterChip(selected = selected == seconds, onClick = { update(seconds) }, label = { Text(uiStrings.getString(TextRes.string.aninya_s_13, seconds)) })
        }
    }
}
