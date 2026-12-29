package com.aninya.feature.details

import com.aninya.core.common.R as TextRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.data.tracker.BbCodeNode
import com.aninya.data.tracker.ShikimoriComment

@Composable
internal fun ShikimoriCommentCard(
    comment: ShikimoriComment,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AsyncImage(
                    model = comment.authorAvatarUrl,
                    contentDescription = comment.authorNickname,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
                Column {
                    Text(
                        text = comment.authorNickname,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                    if (comment.createdAt.isNotBlank()) {
                        Text(
                            text = comment.createdAt,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            comment.nodes.forEach { node ->
                when (node) {
                    is BbCodeNode.PlainText -> {
                        Text(
                            text = node.text,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    is BbCodeNode.Quote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .size(height = 28.dp, width = 3.dp)
                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                node.author?.let { author ->
                                    Text(
                                        text = author,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    text = node.content,
                                    style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    is BbCodeNode.Spoiler -> {
                        InteractiveSpoilerBlock(label = node.label, content = node.content)
                    }
                }
            }
        }
    }
}

@Composable
private fun InteractiveSpoilerBlock(
    label: String,
    content: String,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    var revealed by remember(label, content) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (revealed) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { revealed = !revealed },
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = null,
                    tint = AniNyaTokens.OpeningAmber,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = if (revealed) uiStrings.getString(TextRes.string.aninya_hide, label) else uiStrings.getString(TextRes.string.aninya_tap_to_reveal, label),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = AniNyaTokens.OpeningAmber,
                )
            }
            if (revealed) {
                Text(
                    text = content,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
internal fun ShikimoriCommentComposer(
    isSignedIn: Boolean,
    isPosting: Boolean,
    commentPostedSeq: Int = 0,
    onPost: (String) -> Unit,
    onOpenTrackers: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    if (!isSignedIn) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Войдите в Shikimori, чтобы оставлять комментарии.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (onOpenTrackers != null) {
                    OutlinedButton(
                        onClick = onOpenTrackers,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("Войти")
                    }
                }
            }
        }
        return
    }
    var draft by remember { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(commentPostedSeq) {
        if (commentPostedSeq > 0) {
            draft = ""
        }
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            placeholder = { Text(uiStrings.getString(TextRes.string.aninya_write_a_comment_supports_spoiler_spoiler)) },
            maxLines = 3,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = {
                if (draft.isNotBlank()) {
                    onPost(draft)
                }
            },
            enabled = draft.isNotBlank() && !isPosting,
        ) {
            if (isPosting) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = uiStrings.getString(TextRes.string.aninya_send), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun LoadMoreCommentsButton(
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            OutlinedButton(onClick = onClick, shape = RoundedCornerShape(999.dp)) {
                Text(uiStrings.getString(TextRes.string.aninya_load_more_comments))
            }
        }
    }
}
