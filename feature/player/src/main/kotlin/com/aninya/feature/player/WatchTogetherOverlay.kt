package com.aninya.feature.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.model.episodeLabel
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.aninya.core.player.WatchTogetherChatMessage
import com.aninya.core.player.WatchTogetherClient
import com.aninya.core.player.WatchTogetherReaction
import com.aninya.core.player.WatchTogetherState
import kotlin.math.roundToInt

internal val QUICK_REACTIONS = listOf("🔥", "😂", "😭", "😱", "❤️", "👏")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WatchTogetherDialog(
    context: Context,
    state: WatchTogetherState,
    initialCode: String? = null,
    animeId: String?,
    animeTitle: String?,
    episodeNumber: Int?,
    providerId: String? = null,
    voiceover: String? = null,
    onCreateRoom: (nickname: String) -> Unit,
    onJoinRoom: (code: String, nickname: String) -> Unit,
    onLeaveRoom: () -> Unit,
    onForceSyncNow: () -> Unit,
    onSendReaction: (String) -> Unit,
    onSendChat: (String) -> Unit,
    onToggleHostOnlyControl: ((Boolean) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    var nickname by remember(state.nickname) { mutableStateOf(state.nickname) }
    var roomCodeInput by remember { mutableStateOf(state.roomCode ?: initialCode.orEmpty()) }
    var chatInput by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xEE12121A),
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .heightIn(max = 540.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_watch_together),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_close), tint = Color.White)
                    }
                }

                if (state.roomCode == null) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_chat_and_playback_controls_are_encrypted_anyone),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xBBFFFFFF),
                    )
                    OutlinedTextField(
                        value = nickname,
                        onValueChange = { nickname = it },
                        label = { Text(uiStrings.getString(TextRes.string.aninya_your_nickname)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { onCreateRoom(nickname) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(uiStrings.getString(TextRes.string.aninya_create_a_room))
                    }
                    HorizontalDivider(color = Color(0x22FFFFFF))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = roomCodeInput,
                            onValueChange = { roomCodeInput = it.uppercase() },
                            placeholder = { Text(uiStrings.getString(TextRes.string.aninya_room_code)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = { if (roomCodeInput.isNotBlank()) onJoinRoom(roomCodeInput, nickname) },
                            enabled = WatchTogetherClient.isValidRoomCode(roomCodeInput),
                        ) {
                            Text(uiStrings.getString(TextRes.string.aninya_sign_in))
                        }
                    }
                } else {
                    // Активная комната
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0x26FFFFFF),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_room, state.roomCode),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = if (state.isConnected) uiStrings.getString(TextRes.string.aninya_online, state.peerCount) else uiStrings.getString(TextRes.string.aninya_connecting),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (state.isConnected) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                                )
                            }
                            if (state.peers.isNotEmpty()) {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_participants, state.peers.joinToString(", ")),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xBBFFFFFF),
                                )
                            }
                            if (state.isHost && onToggleHostOnlyControl != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "Только хост управляет",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color(0xDDFFFFFF),
                                    )
                                    Switch(
                                        checked = state.hostOnlyControl,
                                        onCheckedChange = onToggleHostOnlyControl,
                                    )
                                }
                            } else if (state.hostOnlyControl) {
                                Text(
                                    text = "Управление только у хоста комнаты",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFBBF24),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                val code = state.roomCode ?: return@Button
                                val link = WatchTogetherClient.buildInviteLink(
                                    roomCode = code,
                                    animeId = animeId,
                                    episodeNumber = episodeNumber,
                                    providerId = providerId,
                                    voiceover = voiceover,
                                )
                                val msg = buildString {
                                    append(uiStrings.getString(TextRes.string.aninya_join_me_on_aninya))
                                    if (!animeTitle.isNullOrBlank()) {
                                        append(animeTitle)
                                        episodeNumber?.let { append(uiStrings.getString(TextRes.string.aninya_episode_786, it.episodeLabel())) }
                                        append("\n")
                                    }
                                    append(uiStrings.getString(TextRes.string.aninya_room_code_828, code))
                                    append(uiStrings.getString(TextRes.string.aninya_link_829, link))
                                }
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, msg)
                                }
                                context.startActivity(Intent.createChooser(share, uiStrings.getString(TextRes.string.aninya_invite_to_room)))
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(uiStrings.getString(TextRes.string.aninya_invite))
                        }
                        FilledTonalButton(
                            onClick = onForceSyncNow,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(uiStrings.getString(TextRes.string.aninya_sync_to_me))
                        }
                    }

                    // Быстрые реакции
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        QUICK_REACTIONS.forEach { em ->
                            Surface(
                                onClick = { onSendReaction(em) },
                                shape = RoundedCornerShape(999.dp),
                                color = Color(0x28FFFFFF),
                            ) {
                                Text(
                                    text = em,
                                    fontSize = 20.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    // Мини-чат
                    if (state.messages.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            state.messages.takeLast(8).forEach { m ->
                                Text(
                                    text = "${m.sender}: ${m.text}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xEEFFFFFF),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = chatInput,
                            onValueChange = { chatInput = it },
                            placeholder = { Text(uiStrings.getString(TextRes.string.aninya_message)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                if (chatInput.isNotBlank()) {
                                    onSendChat(chatInput)
                                    chatInput = ""
                                }
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = uiStrings.getString(TextRes.string.aninya_send), tint = MaterialTheme.colorScheme.primary)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            onLeaveRoom()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(uiStrings.getString(TextRes.string.aninya_leave_room), color = Color(0xFFF87171))
                    }
                }
            }
        }
    }
}

@Composable
internal fun FloatingReactionsOverlay(
    reactions: List<WatchTogetherReaction>,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        reactions.forEachIndexed { idx, reaction ->
            FloatingReactionBubble(
                reaction = reaction,
                horizontalOffsetDp = (18 + (idx % 3) * 34),
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@Composable
private fun FloatingReactionBubble(
    reaction: WatchTogetherReaction,
    horizontalOffsetDp: Int,
    modifier: Modifier = Modifier,
) {
    val progress = remember(reaction.id) { Animatable(0f) }
    LaunchedEffect(reaction.id) {
        progress.animateTo(1f, tween(durationMillis = 2400))
    }
    val yOffsetPx = -(progress.value * 420f).roundToInt()
    val alpha = if (progress.value < 0.7f) 1f else ((1f - progress.value) / 0.3f).coerceIn(0f, 1f)

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color(0xAA09090D),
        modifier = modifier
            .padding(end = horizontalOffsetDp.dp, bottom = 92.dp)
            .offset { IntOffset(0, yOffsetPx) }
            .alpha(alpha),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(text = reaction.emoji, fontSize = 22.sp)
            Text(
                text = reaction.sender,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
        }
    }
}

@Composable
internal fun LiveChatOverlay(
    messages: List<WatchTogetherChatMessage>,
    modifier: Modifier = Modifier,
) {
    val recent = messages.takeLast(3)
    if (recent.isEmpty()) return
    Column(
        modifier = modifier.padding(start = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        recent.forEach { msg ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0x9909090D),
            ) {
                Text(
                    text = "${msg.sender}: ${msg.text}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}
