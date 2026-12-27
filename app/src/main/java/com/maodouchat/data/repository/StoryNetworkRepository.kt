package com.maodouchat.data.repository

import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.network.api.HttpStoryApiClient
import com.maodouchat.network.api.StoryApi
import com.maodouchat.network.api.StoryFeedSnapshot

internal class StoryNetworkRepository(
    private val api: StoryApi = HttpStoryApiClient(),
    private val friendsApi: suspend (String) -> Result<List<UserDto>> = { token ->
        ContactNetworkRepository().friends(token)
    },
) {
    suspend fun listStories(token: String? = null): Result<StoryFeedSnapshot> =
        api.listStories(token ?: currentAccessToken())

    suspend fun createStory(
        token: String? = null,
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
    ): Result<Story> = api.createStory(
        token = token ?: currentAccessToken(),
        text = text,
        caption = caption,
        backgroundPresetId = backgroundPresetId,
        privacy = privacy,
        ttlHours = ttlHours,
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

    suspend fun getCloseFriends(token: String? = null): Result<List<String>> =
        api.getCloseFriends(token ?: currentAccessToken())

    suspend fun replaceCloseFriends(
        token: String? = null,
        friendIds: List<String>,
    ): Result<List<String>> = api.replaceCloseFriends(token ?: currentAccessToken(), friendIds)

    suspend fun listCandidateFriends(token: String? = null): Result<List<UserDto>> =
        friendsApi(token ?: currentAccessToken())
}
