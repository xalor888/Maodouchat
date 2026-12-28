package com.maodouchat.domain.conversation

enum class StoryPrivacy {
    EVERYONE,
    CONTACTS,
    CLOSE_FRIENDS,
    ONLY_ME,
}

enum class StoryMediaType {
    IMAGE,
    VOICE,
    VIDEO,
}

enum class StoryBackgroundPreset(
    val id: String,
    val startArgb: Long,
    val endArgb: Long,
) {
    OCEAN("ocean", 0xFF0052D4L, 0xFF4364F7L),
    SUNSET("sunset", 0xFFD9465FL, 0xFF7C3AEDL),
    FOREST("forest", 0xFF0F766EL, 0xFF1E3A8AL),
    MIDNIGHT("midnight", 0xFF1E293BL, 0xFF4F46E5L),
    AMBER("amber", 0xFFB45309L, 0xFFBE185DL),
    SLATE("slate", 0xFF334155L, 0xFF0F172AL),
    ;

    companion object {
        fun fromId(id: String?): StoryBackgroundPreset {
            val normalized = id?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == normalized } ?: OCEAN
        }
    }
}

data class Story(
    val id: String,
    val authorId: String,
    val authorName: String,
    val authorAvatar: String? = null,
    val text: String,
    val caption: String = "",
    val backgroundPresetId: String = StoryBackgroundPreset.OCEAN.id,
    val privacy: StoryPrivacy = StoryPrivacy.CONTACTS,
    val createdAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
    val viewCount: Int? = null,
    val mediaType: StoryMediaType? = null,
    val imageUrl: String? = null,
    val mediaWidth: Int? = null,
    val mediaHeight: Int? = null,
    val voiceUrl: String? = null,
    val videoUrl: String? = null,
    val mediaDurationMs: Long? = null,
    val reactionCount: Int? = null,
    val myReaction: String? = null,
) {
    val hasImage: Boolean
        get() = !imageUrl.isNullOrBlank()

    val hasVoice: Boolean
        get() = !voiceUrl.isNullOrBlank()

    val hasVideo: Boolean
        get() = !videoUrl.isNullOrBlank()

    val hasMedia: Boolean
        get() = hasImage || hasVoice || hasVideo
}

data class StoryViewer(
    val userId: String,
    val name: String,
    val avatar: String? = null,
    val viewedAtMs: Long,
    val reaction: String? = null,
    val reactedAtMs: Long? = null,
)

data class StoryReactionSummary(
    val emoji: String,
    val count: Int,
)

data class StoryViewersSnapshot(
    val storyId: String,
    val viewCount: Int,
    val reactionCount: Int,
    val reactionCounts: List<StoryReactionSummary> = emptyList(),
    val viewers: List<StoryViewer> = emptyList(),
    val hasMore: Boolean = false,
)

data class StoryStoreData(
    val stories: List<Story> = emptyList(),
    val viewedStoryIds: Set<String> = emptySet(),
) {
    val isEmpty: Boolean
        get() = stories.isEmpty() && viewedStoryIds.isEmpty()
}

data class StoryRing(
    val authorId: String,
    val authorName: String,
    val authorAvatar: String?,
    val isMine: Boolean,
    val stories: List<Story>,
    val hasUnseen: Boolean,
    val latestCreatedAtMs: Long,
)

enum class StoryValidationError {
    BLANK_TEXT,
    TEXT_TOO_LONG,
    CAPTION_TOO_LONG,
    LIMIT_REACHED,
    INVALID_EXPIRY,
    INVALID_PRIVACY,
    INVALID_IMAGE,
    IMAGE_CONFLICT,
    IMAGE_QUOTA_EXCEEDED,
    INVALID_VOICE,
    VOICE_CONFLICT,
    VOICE_QUOTA_EXCEEDED,
    VOICE_TOO_SHORT,
    VOICE_TOO_LONG,
    MIC_PERMISSION_DENIED,
    VOICE_RECORDING_FAILED,
    INVALID_VIDEO,
    VIDEO_CONFLICT,
    VIDEO_QUOTA_EXCEEDED,
    VIDEO_TOO_SHORT,
    VIDEO_TOO_LONG,
    VIDEO_TOO_LARGE,
    INVALID_REACTION,
    NOT_FOUND,
    FORBIDDEN,
    REPORT_DISABLED,
    REPORT_FAILED,
    RATE_LIMITED,
    MAINTENANCE,
    NETWORK_ERROR,
}

data class StoryMutationResult(
    val data: StoryStoreData,
    val story: Story? = null,
    val error: StoryValidationError? = null,
) {
    val isSuccess: Boolean
        get() = error == null
}

data class StoryViewerStep(
    val ringIndex: Int,
    val storyIndex: Int,
)
