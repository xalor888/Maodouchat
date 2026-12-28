package com.maodouchat.data.repository

import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryViewersSnapshot
import com.maodouchat.network.api.HttpStoryApiClient
import com.maodouchat.network.api.StoryApi
import com.maodouchat.network.api.StoryFeedSnapshot
import com.maodouchat.network.api.UploadedStoryImage
import com.maodouchat.network.api.UploadedStoryVideo
import com.maodouchat.network.api.UploadedStoryVoice
import java.io.File

internal class StoryNetworkRepository(
    private val api: StoryApi = HttpStoryApiClient(),
    private val friendsApi: suspend (String) -> Result<List<UserDto>> = { token ->
        ContactNetworkRepository().friends(token)
    },
) {
    suspend fun listStories(token: String? = null): Result<StoryFeedSnapshot> =
        api.listStories(token ?: currentAccessToken())

    suspend fun uploadStoryImage(
        token: String? = null,
        base64Data: String,
    ): Result<UploadedStoryImage> = api.uploadStoryImage(token ?: currentAccessToken(), base64Data)

    suspend fun deleteStoryImage(
        token: String? = null,
        filename: String,
    ): Result<Unit> = api.deleteStoryImage(token ?: currentAccessToken(), filename)

    suspend fun uploadStoryVoice(
        token: String? = null,
        base64Data: String,
        durationMs: Long,
    ): Result<UploadedStoryVoice> = api.uploadStoryVoice(token ?: currentAccessToken(), base64Data, durationMs)

    suspend fun deleteStoryVoice(
        token: String? = null,
        filename: String,
    ): Result<Unit> = api.deleteStoryVoice(token ?: currentAccessToken(), filename)

    suspend fun downloadStoryVoice(
        token: String? = null,
        voiceUrl: String,
        target: File,
    ): Result<Unit> = api.downloadStoryVoice(token ?: currentAccessToken(), voiceUrl, target)

    suspend fun uploadStoryVideo(
        token: String? = null,
        file: File,
        durationMs: Long,
    ): Result<UploadedStoryVideo> = api.uploadStoryVideo(token ?: currentAccessToken(), file, durationMs)

    suspend fun deleteStoryVideo(
        token: String? = null,
        filename: String,
    ): Result<Unit> = api.deleteStoryVideo(token ?: currentAccessToken(), filename)

    suspend fun downloadStoryVideo(
        token: String? = null,
        videoUrl: String,
        target: File,
    ): Result<Unit> = api.downloadStoryVideo(token ?: currentAccessToken(), videoUrl, target)

    suspend fun createStory(
        token: String? = null,
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        imageUrl: String? = null,
        voiceUrl: String? = null,
        videoUrl: String? = null,
    ): Result<Story> = api.createStory(
        token = token ?: currentAccessToken(),
        text = text,
        caption = caption,
        backgroundPresetId = backgroundPresetId,
        privacy = privacy,
        ttlHours = ttlHours,
        imageUrl = imageUrl,
        voiceUrl = voiceUrl,
        videoUrl = videoUrl,
    )

    suspend fun updatePrivacy(
        token: String? = null,
        storyId: String,
        privacy: StoryPrivacy,
    ): Result<Story> = api.updatePrivacy(token ?: currentAccessToken(), storyId, privacy)

    suspend fun deleteStory(
        token: String? = null,
        storyId: String,
    ): Result<Boolean> = api.deleteStory(token ?: currentAccessToken(), storyId)

    suspend fun markViewed(
        token: String? = null,
        storyId: String,
    ): Result<Boolean> = api.markViewed(token ?: currentAccessToken(), storyId)

    suspend fun listStoryViewers(
        token: String? = null,
        storyId: String,
        limit: Int = StoryPolicy.MAX_VIEWERS_LIST_LIMIT,
    ): Result<StoryViewersSnapshot> = api.listStoryViewers(token ?: currentAccessToken(), storyId, limit)

    suspend fun setReaction(
        token: String? = null,
        storyId: String,
        emoji: String,
    ): Result<String?> = api.setReaction(token ?: currentAccessToken(), storyId, emoji)

    suspend fun removeReaction(
        token: String? = null,
        storyId: String,
    ): Result<String?> = api.removeReaction(token ?: currentAccessToken(), storyId)

    suspend fun getCloseFriends(token: String? = null): Result<List<String>> =
        api.getCloseFriends(token ?: currentAccessToken())

    suspend fun replaceCloseFriends(
        token: String? = null,
        friendIds: List<String>,
    ): Result<List<String>> = api.replaceCloseFriends(token ?: currentAccessToken(), friendIds)

    suspend fun listCandidateFriends(token: String? = null): Result<List<UserDto>> =
        friendsApi(token ?: currentAccessToken())
}
