package com.maodouchat.network.api

import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryStoreData
import com.maodouchat.domain.conversation.StoryViewersSnapshot
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
internal data class StoryItemDto(
    val id: String = "",
    val authorId: String = "",
    val authorName: String = "",
    val authorAvatar: String? = null,
    val text: String = "",
    val caption: String = "",
    val backgroundPresetId: String = StoryBackgroundPreset.OCEAN.id,
    val privacy: String = StoryPrivacy.CONTACTS.name,
    val createdAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
    val viewed: Boolean = false,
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
internal data class StoriesFeedDto(
    val stories: List<StoryItemDto> = emptyList(),
    val viewedStoryIds: List<String> = emptyList(),
    val serverTimeMs: Long = 0L,
)

@Serializable
internal data class CreateStoryBody(
    val text: String,
    val caption: String,
    val backgroundPresetId: String,
    val privacy: String,
    val ttlHours: Int,
    val imageUrl: String? = null,
    val voiceUrl: String? = null,
    val videoUrl: String? = null,
)

@Serializable
internal data class UploadStoryImageBody(
    val base64Data: String,
)

@Serializable
internal data class UploadStoryImageDto(
    val status: String = "",
    val imageUrl: String = "",
    val filename: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0L,
)

data class UploadedStoryImage(
    val imageUrl: String,
    val filename: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
)

@Serializable
internal data class UploadStoryVoiceBody(
    val base64Data: String,
    val durationMs: Long = 0L,
)

@Serializable
internal data class UploadStoryVoiceDto(
    val status: String = "",
    val voiceUrl: String = "",
    val filename: String = "",
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
)

data class UploadedStoryVoice(
    val voiceUrl: String,
    val filename: String,
    val durationMs: Long,
    val sizeBytes: Long,
)

@Serializable
internal data class UploadStoryVideoDto(
    val status: String = "",
    val videoUrl: String = "",
    val filename: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
)

data class UploadedStoryVideo(
    val videoUrl: String,
    val filename: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val sizeBytes: Long,
)

@Serializable
internal data class UpdateStoryPrivacyBody(
    val privacy: String,
)

@Serializable
internal data class StoryCloseFriendsDto(
    val friendIds: List<String> = emptyList(),
)

@Serializable
internal data class StoryViewAckDto(
    val ok: Boolean = false,
    val storyId: String = "",
    val viewed: Boolean = false,
)

@Serializable
internal data class UpdateStoryReactionBody(
    val emoji: String,
)

@Serializable
internal data class StoryReactionAckDto(
    val ok: Boolean = false,
    val storyId: String = "",
    val myReaction: String? = null,
)

@Serializable
internal data class StoryViewerDto(
    val userId: String = "",
    val name: String = "",
    val avatar: String? = null,
    val viewedAtMs: Long = 0L,
    val reaction: String? = null,
    val reactedAtMs: Long? = null,
)

@Serializable
internal data class StoryReactionSummaryDto(
    val emoji: String = "",
    val count: Int = 0,
)

@Serializable
internal data class StoryViewersDto(
    val storyId: String = "",
    val viewCount: Int = 0,
    val reactionCount: Int = 0,
    val reactionCounts: List<StoryReactionSummaryDto> = emptyList(),
    val viewers: List<StoryViewerDto> = emptyList(),
    val hasMore: Boolean = false,
)

@Serializable
internal data class StoryDeleteDto(
    val ok: Boolean = false,
    val storyId: String = "",
    val deleted: Boolean = false,
)

data class StoryFeedSnapshot(
    val data: StoryStoreData,
    val serverTimeMs: Long = 0L,
)

interface StoryApi {
    suspend fun listStories(token: String): Result<StoryFeedSnapshot>
    suspend fun uploadStoryImage(token: String, base64Data: String): Result<UploadedStoryImage>
    suspend fun deleteStoryImage(token: String, filename: String): Result<Unit>
    suspend fun uploadStoryVoice(token: String, base64Data: String, durationMs: Long): Result<UploadedStoryVoice>
    suspend fun deleteStoryVoice(token: String, filename: String): Result<Unit>
    suspend fun downloadStoryVoice(token: String, voiceUrl: String, target: File): Result<Unit>
    suspend fun uploadStoryVideo(token: String, file: File, durationMs: Long): Result<UploadedStoryVideo>
    suspend fun deleteStoryVideo(token: String, filename: String): Result<Unit>
    suspend fun downloadStoryVideo(token: String, videoUrl: String, target: File): Result<Unit>
    suspend fun createStory(
        token: String,
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        imageUrl: String? = null,
        voiceUrl: String? = null,
        videoUrl: String? = null,
    ): Result<Story>
    suspend fun updatePrivacy(
        token: String,
        storyId: String,
        privacy: StoryPrivacy,
    ): Result<Story>
    suspend fun deleteStory(token: String, storyId: String): Result<Boolean>
    suspend fun markViewed(token: String, storyId: String): Result<Boolean>
    suspend fun listStoryViewers(
        token: String,
        storyId: String,
        limit: Int = StoryPolicy.MAX_VIEWERS_LIST_LIMIT,
    ): Result<StoryViewersSnapshot>
    suspend fun setReaction(token: String, storyId: String, emoji: String): Result<String?>
    suspend fun removeReaction(token: String, storyId: String): Result<String?>
    suspend fun getCloseFriends(token: String): Result<List<String>>
    suspend fun replaceCloseFriends(token: String, friendIds: List<String>): Result<List<String>>
}
