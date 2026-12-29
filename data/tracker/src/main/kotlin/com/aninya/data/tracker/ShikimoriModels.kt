package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.WatchStatus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class ShikimoriAccount(
    val userId: Long,
    val nickname: String,
    val avatarUrl: String? = null,
)

data class ShikimoriComment(
    val id: Long,
    val authorNickname: String,
    val authorAvatarUrl: String?,
    val createdAt: String,
    val rawBody: String,
    val nodes: List<BbCodeNode>,
)

data class ShikimoriCommentsPage(
    val topicId: Long?,
    val comments: List<ShikimoriComment>,
    val hasMore: Boolean,
)

data class ShikimoriSyncSummary(
    val pushedCount: Int,
    val pulledCount: Int,
    val failedCount: Int,
)

@Serializable
data class SyncRatePayload(
    val shikimoriId: Long,
    val status: WatchStatus,
    val episodes: Int,
    val score: Int = 0,
    val rewatchCount: Int = 0,
    val userNote: String? = null,
)

@Serializable
internal data class ShikimoriTokenDto(
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("refresh_token") val refreshToken: String = "",
    @SerialName("expires_in") val expiresIn: Long = 86_400L,
    @SerialName("created_at") val createdAt: Long = 0L,
)

@Serializable
internal data class ShikimoriWhoAmIDto(
    val id: Long = 0L,
    val nickname: String = "",
    val avatar: String? = null,
)

@Serializable
internal data class ShikimoriUserRateDto(
    val id: Long = 0L,
    @SerialName("user_id") val userId: Long = 0L,
    @SerialName("target_id") val targetId: Long = 0L,
    @SerialName("target_type") val targetType: String = "Anime",
    val status: String = "watching",
    val episodes: Int = 0,
    val score: Int = 0,
    val rewatches: Int = 0,
    val text: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
internal data class ShikimoriAnimeTopicDto(
    val id: Long = 0L,
    @SerialName("topic_id") val topicId: Long? = null,
)

@Serializable
internal data class ShikimoriCommentDto(
    val id: Long = 0L,
    val body: String = "",
    @SerialName("created_at") val createdAt: String = "",
    val user: ShikimoriCommentUserDto? = null,
)

@Serializable
internal data class ShikimoriCommentUserDto(
    val nickname: String = appText(TextRes.string.aninya_anonymous),
    val avatar: String? = null,
)

internal fun WatchStatus.toShikimoriStatus(): String = when (this) {
    WatchStatus.WATCHING -> "watching"
    WatchStatus.PLANNED -> "planned"
    WatchStatus.COMPLETED -> "completed"
    WatchStatus.ON_HOLD -> "on_hold"
    WatchStatus.DROPPED -> "dropped"
}

internal fun String.fromShikimoriStatus(): WatchStatus = when (lowercase().trim()) {
    "watching", "rewatching" -> WatchStatus.WATCHING
    "planned" -> WatchStatus.PLANNED
    "completed" -> WatchStatus.COMPLETED
    "on_hold" -> WatchStatus.ON_HOLD
    "dropped" -> WatchStatus.DROPPED
    else -> WatchStatus.PLANNED
}
