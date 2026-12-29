package com.aninya.app

import com.aninya.core.common.R as TextRes
import android.content.ComponentName
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.LocalProfile
import com.aninya.core.common.LocalProfiles
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class LocalProfileViewModel @Inject constructor(
    private val profiles: LocalProfiles,
    val active: LocalProfile,
) : ViewModel() {
    val choices = profiles.list()
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf(false)
        private set

    fun switch(id: String?, name: String, onSelected: () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                if (id == null) profiles.createAndSelect(name) else profiles.select(id)
            }
            if (saved) {
                onSelected()
            } else {
                busy = false
                error = true
            }
        }
    }
}

@Composable
internal fun LocalProfilePicker(viewModel: LocalProfileViewModel = hiltViewModel()) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { open = true }) {
        Text(uiStrings.getString(TextRes.string.aninya_switch_profile, viewModel.active.name))
    }
    if (!open) return

    fun switch(id: String?) {
        viewModel.switch(id, name) {
            // New task drops the previous profile's navigation, player and ViewModel state.
            context.startActivity(Intent.makeRestartActivityTask(ComponentName(context, MainActivity::class.java)))
        }
    }
    AlertDialog(
        onDismissRequest = { if (!viewModel.busy) open = false },
        title = { Text(uiStrings.getString(TextRes.string.aninya_local_profiles)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    uiStrings.getString(TextRes.string.aninya_each_profile_has_its_own_library_history) +
                        uiStrings.getString(TextRes.string.aninya_network_and_extensions_are_shared_anyone_with),
                    style = MaterialTheme.typography.bodySmall,
                )
                viewModel.choices.forEach { profile ->
                    val current = profile.id == viewModel.active.id
                    TextButton(
                        enabled = !current && !viewModel.busy,
                        onClick = { switch(profile.id) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (current) "✓ ${profile.name}" else profile.name)
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text(uiStrings.getString(TextRes.string.aninya_new_profile_name)) },
                    singleLine = true,
                    enabled = !viewModel.busy,
                )
                if (viewModel.error) {
                    Text(uiStrings.getString(TextRes.string.aninya_could_not_save_this_profile_check_the), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !viewModel.busy && name.isNotBlank() &&
                    viewModel.choices.none { it.name.equals(name.trim(), true) },
                onClick = { switch(null) },
            ) { Text(uiStrings.getString(TextRes.string.aninya_create_and_switch)) }
        },
        dismissButton = {
            TextButton(enabled = !viewModel.busy, onClick = { open = false }) { Text(uiStrings.getString(TextRes.string.aninya_close)) }
        },
    )
}
