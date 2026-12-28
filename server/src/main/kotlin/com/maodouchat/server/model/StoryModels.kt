package com.maodouchat.server.model

import kotlinx.serialization.Serializable

@Serializable
data class StoryItemResponse(
    val id: String,
    val authorId: String,
    val authorName: String,
    val authorAvatar: String? = null,
    val text: String,
    val caption: String,
    val backgroundPresetId: String,
    val privacy: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val viewed: Boolean,
    val viewCount: Int? = null,
    val reactionCount: Int? = null,
    val myReaction: String? = null,
    val mediaType: String? = null,
    val imageUrl: String? = null,
    val mediaWidth: Int? = null,
    val mediaHeight: Int? = null,
    val voiceUrl: String? = null,
    val videoUrl: String? = null,
    val mediaDurationMs: Long? = null,
)

@Serializable
data class StoriesFeedResponse(
    val stories: List<StoryItemResponse>,
    val viewedStoryIds: List<String>,
    val serverTimeMs: Long,
)

@Serializable
data class CreateStoryRequest(
    val text: String = "",
    val caption: String = "",
    val backgroundPresetId: String = "ocean",
    val privacy: String = "CONTACTS",
    val ttlHours: Int = 24,
    val imageUrl: String? = null,
    val voiceUrl: String? = null,
    val videoUrl: String? = null,
)

@Serializable
data class UploadStoryImageRequest(
    val base64Data: String = "",
)

@Serializable
data class UploadStoryImageResponse(
    val status: String,
    val imageUrl: String,
    val filename: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
)

@Serializable
data class UploadStoryVoiceRequest(
    val base64Data: String = "",
    val durationMs: Long = 0L,
)

@Serializable
data class UploadStoryVoiceResponse(
    val status: String,
    val voiceUrl: String,
    val filename: String,
    val durationMs: Long,
    val sizeBytes: Long,
)

@Serializable
data class UploadStoryVideoResponse(
    val status: String,
    val videoUrl: String,
    val filename: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val sizeBytes: Long,
)

@Serializable
data class UpdateStoryPrivacyRequest(
    val privacy: String = "",
)

@Serializable
data class StoryDeleteResponse(
    val ok: Boolean,
    val storyId: String,
    val deleted: Boolean,
)

@Serializable
data class StoryViewAckResponse(
    val ok: Boolean,
    val storyId: String,
    val viewed: Boolean,
)

@Serializable
data class UpdateStoryReactionRequest(
    val emoji: String = "",
)

@Serializable
data class StoryReactionAckResponse(
    val ok: Boolean,
    val storyId: String,
    val myReaction: String? = null,
)

@Serializable
data class StoryViewerResponse(
    val userId: String,
    val name: String,
    val avatar: String? = null,
    val viewedAtMs: Long,
    val reaction: String? = null,
    val reactedAtMs: Long? = null,
)

@Serializable
data class StoryReactionSummaryResponse(
    val emoji: String,
    val count: Int,
)

@Serializable
data class StoryViewersResponse(
    val storyId: String,
    val viewCount: Int,
    val reactionCount: Int,
    val reactionCounts: List<StoryReactionSummaryResponse> = emptyList(),
    val viewers: List<StoryViewerResponse> = emptyList(),
    val hasMore: Boolean = false,
)

@Serializable
data class StoryCloseFriendsResponse(
    val friendIds: List<String>,
)

@Serializable
data class UpdateStoryCloseFriendsRequest(
    val friendIds: List<String> = emptyList(),
)
