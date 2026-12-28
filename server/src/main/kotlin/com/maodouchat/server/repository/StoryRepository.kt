package com.maodouchat.server.repository

import com.maodouchat.server.model.StoriesFeedResponse
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.util.UUID

class StoryRepository(
    internal val clock: () -> Long = System::currentTimeMillis,
    internal val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    suspend fun listVisibleStories(
        viewerId: String,
        nowMs: Long = clock(),
    ): StoriesFeedResponse = listVisibleStoriesImpl(viewerId, nowMs)

    suspend fun uploadStoryImage(
        authorId: String,
        base64Data: String,
        nowMs: Long = clock(),
    ): StoryImageUploadResult = uploadStoryImageImpl(authorId, base64Data, nowMs)

    suspend fun deleteUnclaimedStoryImage(filename: String, userId: String): Boolean =
        deleteUnclaimedStoryImageImpl(filename, userId)

    suspend fun resolveViewableImageStory(
        filename: String,
        viewerId: String,
        nowMs: Long = clock(),
    ): StoryImageAccessResult = resolveViewableImageStoryImpl(filename, viewerId, nowMs)

    suspend fun uploadStoryVoice(
        authorId: String,
        base64Data: String,
        durationMs: Long = 0L,
        nowMs: Long = clock(),
    ): StoryVoiceUploadResult = uploadStoryVoiceImpl(authorId, base64Data, durationMs, nowMs)

    suspend fun deleteUnclaimedStoryVoice(filename: String, userId: String): Boolean =
        deleteUnclaimedStoryVoiceImpl(filename, userId)

    suspend fun resolveViewableVoiceStory(
        filename: String,
        viewerId: String,
        nowMs: Long = clock(),
    ): StoryVoiceAccessResult = resolveViewableVoiceStoryImpl(filename, viewerId, nowMs)

    suspend fun uploadStoryVideo(
        authorId: String,
        videoFile: File,
        durationMs: Long = 0L,
        nowMs: Long = clock(),
    ): StoryVideoUploadResult = uploadStoryVideoImpl(authorId, videoFile, durationMs, nowMs)

    suspend fun deleteUnclaimedStoryVideo(filename: String, userId: String): Boolean =
        deleteUnclaimedStoryVideoImpl(filename, userId)

    suspend fun resolveViewableVideoStory(
        filename: String,
        viewerId: String,
        nowMs: Long = clock(),
    ): StoryVideoAccessResult = resolveViewableVideoStoryImpl(filename, viewerId, nowMs)

    suspend fun createStory(
        authorId: String,
        text: String,
        caption: String = "",
        backgroundPresetId: String = DEFAULT_BACKGROUND_PRESET,
        privacy: String = PRIVACY_CONTACTS,
        ttlHours: Int = DEFAULT_TTL_HOURS,
        nowMs: Long = clock(),
        imageUrl: String? = null,
        voiceUrl: String? = null,
        videoUrl: String? = null,
    ): StoryCreateResult = createStoryImpl(
        authorId = authorId,
        text = text,
        caption = caption,
        backgroundPresetId = backgroundPresetId,
        privacy = privacy,
        ttlHours = ttlHours,
        nowMs = nowMs,
        imageUrl = imageUrl,
        voiceUrl = voiceUrl,
        videoUrl = videoUrl,
    )

    suspend fun updatePrivacy(
        storyId: String,
        actorId: String,
        privacy: String,
        nowMs: Long = clock(),
    ): StoryUpdatePrivacyResult = updatePrivacyImpl(storyId, actorId, privacy, nowMs)

    suspend fun deleteStory(
        storyId: String,
        actorId: String,
        nowMs: Long = clock(),
    ): StoryDeleteResult = deleteStoryImpl(storyId, actorId, nowMs)

    suspend fun getStoryAuthorId(storyId: String): String? = getStoryAuthorIdImpl(storyId)

    internal fun deleteStoryForModerationInTx(
        storyId: String,
        nowMs: Long = clock(),
    ): StoryModerationDeleteResult = deleteStoryForModerationInTxImpl(storyId, nowMs)

    internal suspend fun cleanupDeletedStoryMedia(filename: String): Boolean =
        cleanupDeletedStoryMediaImpl(filename)

    suspend fun markViewed(
        storyId: String,
        viewerId: String,
        nowMs: Long = clock(),
    ): StoryViewResult = markViewedImpl(storyId, viewerId, nowMs)

    suspend fun listStoryViewers(
        storyId: String,
        actorId: String,
        limit: Int = MAX_VIEWERS_LIST_LIMIT,
        nowMs: Long = clock(),
    ): StoryViewersResult = listStoryViewersImpl(storyId, actorId, limit, nowMs)

    suspend fun setReaction(
        storyId: String,
        actorId: String,
        emoji: String,
        nowMs: Long = clock(),
    ): StoryReactionResult = setReactionImpl(storyId, actorId, emoji, nowMs)

    suspend fun removeReaction(
        storyId: String,
        actorId: String,
        nowMs: Long = clock(),
    ): StoryReactionResult = removeReactionImpl(storyId, actorId, nowMs)

    suspend fun getCloseFriends(ownerId: String): List<String> = getCloseFriendsImpl(ownerId)

    suspend fun replaceCloseFriends(
        ownerId: String,
        friendIds: List<String>,
        nowMs: Long = clock(),
    ): StoryCloseFriendsReplaceResult = replaceCloseFriendsImpl(ownerId, friendIds, nowMs)

    suspend fun purgeExpiredStories(nowMs: Long = clock()): Int = purgeExpiredStoriesImpl(nowMs)

    suspend fun deleteStaleUnreferencedImages(
        olderThan: Long = clock() - STORY_IMAGE_ORPHAN_GRACE_MS,
    ): Int = deleteStaleUnreferencedImagesImpl(olderThan)

    suspend fun deleteStaleUnreferencedVoices(
        olderThan: Long = clock() - STORY_IMAGE_ORPHAN_GRACE_MS,
    ): Int = deleteStaleUnreferencedVoicesImpl(olderThan)

    suspend fun deleteStaleUnreferencedVideos(
        olderThan: Long = clock() - STORY_IMAGE_ORPHAN_GRACE_MS,
    ): Int = deleteStaleUnreferencedVideosImpl(olderThan)

    companion object {
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 60L * MINUTE_MS
        const val DEFAULT_TTL_HOURS = 24
        const val MAX_TEXT_LENGTH = 200
        const val MAX_CAPTION_LENGTH = 120
        const val MAX_STORIES_PER_AUTHOR = 20
        const val MAX_TOTAL_FEED_STORIES = 200
        const val MAX_CLOSE_FRIENDS = 500
        const val MAX_REACTION_LENGTH = 16
        const val MAX_VIEWERS_LIST_LIMIT = 100
        const val MAX_UNCLAIMED_STORY_IMAGES_PER_USER = 5
        const val MAX_UNCLAIMED_STORY_VOICES_PER_USER = 5
        const val MAX_UNCLAIMED_STORY_VIDEOS_PER_USER = 3
        const val MIN_VOICE_DURATION_MS = 500L
        const val MAX_VOICE_DURATION_MS = 30_000L
        const val MAX_VOICE_CONTAINER_DURATION_MS = 32_000L
        const val MAX_VOICE_BYTES = 1_500_000
        const val MAX_BASE64_VOICE_CHARS = 2_000_000
        const val MIN_VIDEO_DURATION_MS = 500L
        const val MAX_VIDEO_DURATION_MS = 30_000L
        const val MAX_VIDEO_CONTAINER_DURATION_MS = 32_000L
        const val MAX_VIDEO_BYTES = 8_000_000
        const val MAX_VIDEO_DIMENSION = 3_840
        const val MAX_VIDEO_PIXELS = 3_840L * 2_160L
        const val STORY_IMAGE_ORPHAN_GRACE_MS = 60L * 60L * 1_000L
        const val MEDIA_TYPE_IMAGE = "IMAGE"
        const val MEDIA_TYPE_VOICE = "VOICE"
        const val MEDIA_TYPE_VIDEO = "VIDEO"
        const val DEFAULT_BACKGROUND_PRESET = "ocean"
        const val PRIVACY_EVERYONE = "EVERYONE"
        const val PRIVACY_CONTACTS = "CONTACTS"
        const val PRIVACY_CLOSE_FRIENDS = "CLOSE_FRIENDS"
        const val PRIVACY_ONLY_ME = "ONLY_ME"

        internal val storyImageLock = Mutex()
        val TTL_HOUR_PRESETS: Set<Int> = setOf(6, 12, 24, 48)
        val ALLOWED_BACKGROUND_PRESETS: Set<String> = setOf(
            "ocean", "sunset", "forest", "midnight", "amber", "slate",
        )
        val ALLOWED_PRIVACIES: Set<String> = setOf(
            PRIVACY_EVERYONE, PRIVACY_CONTACTS, PRIVACY_CLOSE_FRIENDS, PRIVACY_ONLY_ME,
        )
        val ALLOWED_REACTIONS: List<String> = listOf("❤️", "👍", "😂", "😮", "😢", "🔥")
        private val ALLOWED_REACTION_SET: Set<String> = ALLOWED_REACTIONS.toSet()
        internal val ALLOWED_REACTION_ORDER: Map<String, Int> =
            ALLOWED_REACTIONS.withIndex().associate { (index, emoji) -> emoji to index }

        private val HORIZONTAL_SPACES = Regex("[ \\t\\r]+")
        private val EXCESS_NEWLINES = Regex("\\n{3,}")
        private val ALL_WHITESPACE = Regex("\\s+")

        fun normalizeText(raw: String): String =
            raw.replace("\r\n", "\n")
                .replace(HORIZONTAL_SPACES, " ")
                .lines()
                .joinToString("\n") { it.trim() }
                .replace(EXCESS_NEWLINES, "\n\n")
                .trim()

        fun normalizeCaption(raw: String): String =
            raw.replace(ALL_WHITESPACE, " ").trim()

        fun normalizePrivacy(raw: String?): String? {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            return normalized.takeIf { it in ALLOWED_PRIVACIES }
        }

        fun normalizeReaction(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed.length > MAX_REACTION_LENGTH) return null
            return trimmed.takeIf { it in ALLOWED_REACTION_SET }
        }

        fun normalizeBackgroundPreset(raw: String?): String {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return if (normalized in ALLOWED_BACKGROUND_PRESETS) normalized else DEFAULT_BACKGROUND_PRESET
        }
    }
}
