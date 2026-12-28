package com.maodouchat.server.repository

import com.maodouchat.server.model.StoryItemResponse
import com.maodouchat.server.model.StoryViewersResponse
import com.maodouchat.server.service.SavedStoryImage
import com.maodouchat.server.service.SavedStoryVideo
import com.maodouchat.server.service.SavedStoryVoice

data class StoryBroadcastAudience(
    val authorId: String,
    val privacy: String,
    val closeFriendIdsOverride: Set<String>? = null,
)

sealed interface StoryError {
    data object BlankText : StoryError
    data object TextTooLong : StoryError
    data object CaptionTooLong : StoryError
    data object InvalidExpiry : StoryError
    data object InvalidPrivacy : StoryError
    data object InvalidImage : StoryError
    data object ImageConflict : StoryError
    data object ImageQuotaExceeded : StoryError
    data object InvalidVoice : StoryError
    data object VoiceConflict : StoryError
    data object VoiceQuotaExceeded : StoryError
    data object InvalidVideo : StoryError
    data object VideoConflict : StoryError
    data object VideoQuotaExceeded : StoryError
    data object VideoTooLarge : StoryError
    data object InvalidReaction : StoryError
    data object LimitReached : StoryError
    data object NotFound : StoryError
    data object Forbidden : StoryError
    data object CloseFriendsTooMany : StoryError
}

sealed interface StoryImageUploadResult {
    data class Uploaded(val image: SavedStoryImage) : StoryImageUploadResult
    data class Failed(val error: StoryError) : StoryImageUploadResult
}

sealed interface StoryImageAccessResult {
    data class Allowed(val storyId: String, val filename: String) : StoryImageAccessResult
    data object NotFound : StoryImageAccessResult
    data object Forbidden : StoryImageAccessResult
}

sealed interface StoryVoiceUploadResult {
    data class Uploaded(val voice: SavedStoryVoice) : StoryVoiceUploadResult
    data class Failed(val error: StoryError) : StoryVoiceUploadResult
}

sealed interface StoryVoiceAccessResult {
    data class Allowed(val storyId: String, val filename: String) : StoryVoiceAccessResult
    data object NotFound : StoryVoiceAccessResult
    data object Forbidden : StoryVoiceAccessResult
}

sealed interface StoryVideoUploadResult {
    data class Uploaded(val video: SavedStoryVideo) : StoryVideoUploadResult
    data class Failed(val error: StoryError) : StoryVideoUploadResult
}

sealed interface StoryVideoAccessResult {
    data class Allowed(val storyId: String, val filename: String) : StoryVideoAccessResult
    data object NotFound : StoryVideoAccessResult
    data object Forbidden : StoryVideoAccessResult
}

sealed interface StoryCreateResult {
    data class Created(
        val story: StoryItemResponse,
        val audience: StoryBroadcastAudience,
    ) : StoryCreateResult

    data class Failed(val error: StoryError) : StoryCreateResult
}

sealed interface StoryUpdatePrivacyResult {
    data class Updated(
        val story: StoryItemResponse,
        val previousAudience: StoryBroadcastAudience,
        val nextAudience: StoryBroadcastAudience,
    ) : StoryUpdatePrivacyResult

    data class Failed(val error: StoryError) : StoryUpdatePrivacyResult
}

sealed interface StoryDeleteResult {
    data class Deleted(
        val storyId: String,
        val audience: StoryBroadcastAudience,
    ) : StoryDeleteResult

    data class Failed(val error: StoryError) : StoryDeleteResult
}

sealed interface StoryModerationDeleteResult {
    data class Deleted(
        val storyId: String,
        val audience: StoryBroadcastAudience,
        val mediaFilename: String?,
        val wasActive: Boolean,
    ) : StoryModerationDeleteResult

    data object AlreadyGone : StoryModerationDeleteResult
}

sealed interface StoryViewResult {
    data class Viewed(
        val storyId: String,
        val authorId: String,
        val newlyViewed: Boolean,
    ) : StoryViewResult

    data class Failed(val error: StoryError) : StoryViewResult
}

sealed interface StoryViewersResult {
    data class Loaded(val response: StoryViewersResponse) : StoryViewersResult
    data class Failed(val error: StoryError) : StoryViewersResult
}

sealed interface StoryReactionResult {
    data class Updated(
        val storyId: String,
        val authorId: String,
        val myReaction: String?,
        val changed: Boolean,
    ) : StoryReactionResult

    data class Failed(val error: StoryError) : StoryReactionResult
}

sealed interface StoryCloseFriendsReplaceResult {
    data class Updated(
        val friendIds: List<String>,
        val affectedUserIds: Set<String>,
    ) : StoryCloseFriendsReplaceResult

    data class Failed(val error: StoryError) : StoryCloseFriendsReplaceResult
}
