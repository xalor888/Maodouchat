package com.maodouchat.network.api

import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryViewersSnapshot
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.serialization.SerializationException
import okhttp3.Request
import okhttp3.Response
import java.io.File

internal class HttpStoryApiClient(
    baseUrl: () -> String = { ApiConfig.BASE_URL },
    execute: suspend (Request) -> Result<String> = { req ->
        ApiService.executeForText(req, "stories")
    },
    executeStreaming: suspend (Request) -> Response = { req ->
        ApiService.executeStreamingWithRefresh(req)
    },
) : StoryApi {

    private val transport = StoryApiTransport(baseUrl = baseUrl, execute = execute)
    private val mediaClient = StoryMediaClient(transport = transport, executeStreaming = executeStreaming)

    override suspend fun listStories(token: String): Result<StoryFeedSnapshot> =
        transport.run(token) {
            get("/api/stories", StoriesFeedDto.serializer()).toDomain()
        }

    override suspend fun uploadStoryImage(
        token: String,
        base64Data: String,
    ): Result<UploadedStoryImage> = mediaClient.uploadImage(token, base64Data)

    override suspend fun deleteStoryImage(token: String, filename: String): Result<Unit> =
        mediaClient.deleteImage(token, filename)

    override suspend fun uploadStoryVoice(
        token: String,
        base64Data: String,
        durationMs: Long,
    ): Result<UploadedStoryVoice> = mediaClient.uploadVoice(token, base64Data, durationMs)

    override suspend fun deleteStoryVoice(token: String, filename: String): Result<Unit> =
        mediaClient.deleteVoice(token, filename)

    override suspend fun downloadStoryVoice(
        token: String,
        voiceUrl: String,
        target: File,
    ): Result<Unit> = mediaClient.downloadVoice(token, voiceUrl, target)

    override suspend fun uploadStoryVideo(
        token: String,
        file: File,
        durationMs: Long,
    ): Result<UploadedStoryVideo> = mediaClient.uploadVideo(token, file, durationMs)

    override suspend fun deleteStoryVideo(token: String, filename: String): Result<Unit> =
        mediaClient.deleteVideo(token, filename)

    override suspend fun downloadStoryVideo(
        token: String,
        videoUrl: String,
        target: File,
    ): Result<Unit> = mediaClient.downloadVideo(token, videoUrl, target)

    override suspend fun createStory(
        token: String,
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        imageUrl: String?,
        voiceUrl: String?,
        videoUrl: String?,
    ): Result<Story> = transport.run(token) {
        postJson(
            path = "/api/stories",
            body = CreateStoryBody(
                text = text,
                caption = caption,
                backgroundPresetId = backgroundPresetId,
                privacy = privacy.name,
                ttlHours = ttlHours,
                imageUrl = imageUrl?.trim()?.takeIf { it.isNotEmpty() },
                voiceUrl = voiceUrl?.trim()?.takeIf { it.isNotEmpty() },
                videoUrl = videoUrl?.trim()?.takeIf { it.isNotEmpty() },
            ),
            requestSerializer = CreateStoryBody.serializer(),
            responseSerializer = StoryItemDto.serializer(),
        ).toDomainOrNull() ?: throw SerializationException("invalid story response")
    }

    override suspend fun updatePrivacy(
        token: String,
        storyId: String,
        privacy: StoryPrivacy,
    ): Result<Story> = transport.run(token) {
        val encodedId = encodeSegment(storyId)
        putJson(
            path = "/api/stories/$encodedId/privacy",
            body = UpdateStoryPrivacyBody(privacy = privacy.name),
            requestSerializer = UpdateStoryPrivacyBody.serializer(),
            responseSerializer = StoryItemDto.serializer(),
        ).toDomainOrNull() ?: throw SerializationException("invalid story response")
    }

    override suspend fun deleteStory(token: String, storyId: String): Result<Boolean> =
        transport.run(token) {
            val encodedId = encodeSegment(storyId)
            val dto = delete("/api/stories/$encodedId", StoryDeleteDto.serializer())
            dto.ok && dto.deleted
        }

    override suspend fun markViewed(token: String, storyId: String): Result<Boolean> =
        transport.run(token) {
            val encodedId = encodeSegment(storyId)
            val dto = postRawJson("/api/stories/$encodedId/view", "{}", StoryViewAckDto.serializer())
            dto.ok && dto.viewed
        }

    override suspend fun listStoryViewers(
        token: String,
        storyId: String,
        limit: Int,
    ): Result<StoryViewersSnapshot> = transport.run(token) {
        val encodedId = encodeSegment(storyId)
        val safeLimit = limit.coerceIn(1, StoryPolicy.MAX_VIEWERS_LIST_LIMIT)
        get("/api/stories/$encodedId/viewers?limit=$safeLimit", StoryViewersDto.serializer())
            .toDomain(fallbackStoryId = storyId.trim())
    }

    override suspend fun setReaction(
        token: String,
        storyId: String,
        emoji: String,
    ): Result<String?> = transport.run(token) {
        val normalized = StoryPolicy.normalizeReaction(emoji)
            ?: throw IllegalArgumentException("invalid story reaction")
        val encodedId = encodeSegment(storyId)
        val dto = putJson(
            path = "/api/stories/$encodedId/reaction",
            body = UpdateStoryReactionBody(emoji = normalized),
            requestSerializer = UpdateStoryReactionBody.serializer(),
            responseSerializer = StoryReactionAckDto.serializer(),
        )
        if (!dto.ok) throw SerializationException("invalid story reaction response")
        StoryPolicy.normalizeReaction(dto.myReaction)
    }

    override suspend fun removeReaction(
        token: String,
        storyId: String,
    ): Result<String?> = transport.run(token) {
        val encodedId = encodeSegment(storyId)
        val dto = delete("/api/stories/$encodedId/reaction", StoryReactionAckDto.serializer())
        if (!dto.ok) throw SerializationException("invalid story reaction response")
        StoryPolicy.normalizeReaction(dto.myReaction)
    }

    override suspend fun getCloseFriends(token: String): Result<List<String>> =
        transport.run(token) {
            normalizeStoryFriendIds(get("/api/stories/close-friends", StoryCloseFriendsDto.serializer()).friendIds)
        }

    override suspend fun replaceCloseFriends(
        token: String,
        friendIds: List<String>,
    ): Result<List<String>> = transport.run(token) {
        val dto = putJson(
            path = "/api/stories/close-friends",
            body = StoryCloseFriendsDto(friendIds = friendIds),
            requestSerializer = StoryCloseFriendsDto.serializer(),
            responseSerializer = StoryCloseFriendsDto.serializer(),
        )
        normalizeStoryFriendIds(dto.friendIds)
    }
}
