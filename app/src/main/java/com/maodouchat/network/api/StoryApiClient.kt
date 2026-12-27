package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryStoreData
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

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
    suspend fun createStory(
        token: String,
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
    ): Result<Story>
    suspend fun updatePrivacy(
        token: String,
        storyId: String,
        privacy: StoryPrivacy,
    ): Result<Story>
    suspend fun deleteStory(token: String, storyId: String): Result<Boolean>
    suspend fun markViewed(token: String, storyId: String): Result<Boolean>
    suspend fun getCloseFriends(token: String): Result<List<String>>
    suspend fun replaceCloseFriends(token: String, friendIds: List<String>): Result<List<String>>
}

internal fun mapStoryError(error: Throwable?): StoryValidationError {
    val apiError = error as? ApiException ?: return StoryValidationError.NETWORK_ERROR
    return when (apiError.serverCode) {
        "STORY_BLANK_TEXT" -> StoryValidationError.BLANK_TEXT
        "STORY_TEXT_TOO_LONG" -> StoryValidationError.TEXT_TOO_LONG
        "STORY_CAPTION_TOO_LONG" -> StoryValidationError.CAPTION_TOO_LONG
        "STORY_INVALID_EXPIRY" -> StoryValidationError.INVALID_EXPIRY
        "STORY_INVALID_PRIVACY" -> StoryValidationError.INVALID_PRIVACY
        "STORY_LIMIT_REACHED" -> StoryValidationError.LIMIT_REACHED
        "STORY_NOT_FOUND" -> StoryValidationError.NOT_FOUND
        "STORY_FORBIDDEN" -> StoryValidationError.FORBIDDEN
        "RATE_LIMITED" -> StoryValidationError.RATE_LIMITED
        "MAINTENANCE" -> StoryValidationError.MAINTENANCE
        else -> when (apiError.statusCode) {
            403 -> StoryValidationError.FORBIDDEN
            404 -> StoryValidationError.NOT_FOUND
            409 -> StoryValidationError.LIMIT_REACHED
            429 -> StoryValidationError.RATE_LIMITED
            503 -> StoryValidationError.MAINTENANCE
            else -> StoryValidationError.NETWORK_ERROR
        }
    }
}

internal class HttpStoryApiClient(
    private val baseUrl: () -> String = { ApiConfig.BASE_URL },
    private val execute: suspend (Request) -> Result<String> = { req ->
        ApiService.executeForText(req, "stories")
    },
) : StoryApi {

    override suspend fun listStories(token: String): Result<StoryFeedSnapshot> = runRequest { base ->
        val req = Request.Builder()
            .url("$base/api/stories")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val body = execute(req).getOrThrow()
        val dto = storyJson.decodeFromString<StoriesFeedDto>(body)
        val stories = dto.stories.mapNotNull { it.toDomainOrNull() }
        val viewedIds = dto.viewedStoryIds
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        dto.stories.forEach { item ->
            val cleanId = item.id.trim()
            if (item.viewed && cleanId.isNotEmpty()) viewedIds += cleanId
        }
        StoryFeedSnapshot(
            data = StoryStoreData(stories = stories, viewedStoryIds = viewedIds),
            serverTimeMs = dto.serverTimeMs,
        )
    }

    override suspend fun createStory(
        token: String,
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
    ): Result<Story> = runRequest { base ->
        val payload = storyJson.encodeToString(
            CreateStoryBody(
                text = text,
                caption = caption,
                backgroundPresetId = backgroundPresetId,
                privacy = privacy.name,
                ttlHours = ttlHours,
            ),
        )
        val req = Request.Builder()
            .url("$base/api/stories")
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        storyJson.decodeFromString<StoryItemDto>(body).toDomainOrNull()
            ?: throw SerializationException("invalid story response")
    }

    override suspend fun updatePrivacy(
        token: String,
        storyId: String,
        privacy: StoryPrivacy,
    ): Result<Story> = runRequest { base ->
        val encodedId = encodeSegment(storyId)
        val payload = storyJson.encodeToString(UpdateStoryPrivacyBody(privacy = privacy.name))
        val req = Request.Builder()
            .url("$base/api/stories/$encodedId/privacy")
            .header("Authorization", "Bearer $token")
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        storyJson.decodeFromString<StoryItemDto>(body).toDomainOrNull()
            ?: throw SerializationException("invalid story response")
    }

    override suspend fun deleteStory(token: String, storyId: String): Result<Boolean> = runRequest { base ->
        val encodedId = encodeSegment(storyId)
        val req = Request.Builder()
            .url("$base/api/stories/$encodedId")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        val body = execute(req).getOrThrow()
        val dto = storyJson.decodeFromString<StoryDeleteDto>(body)
        dto.ok && dto.deleted
    }

    override suspend fun markViewed(token: String, storyId: String): Result<Boolean> = runRequest { base ->
        val encodedId = encodeSegment(storyId)
        val req = Request.Builder()
            .url("$base/api/stories/$encodedId/view")
            .header("Authorization", "Bearer $token")
            .post("{}".toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        val dto = storyJson.decodeFromString<StoryViewAckDto>(body)
        dto.ok && dto.viewed
    }

    override suspend fun getCloseFriends(token: String): Result<List<String>> = runRequest { base ->
        val req = Request.Builder()
            .url("$base/api/stories/close-friends")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val body = execute(req).getOrThrow()
        storyJson.decodeFromString<StoryCloseFriendsDto>(body).friendIds
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    override suspend fun replaceCloseFriends(
        token: String,
        friendIds: List<String>,
    ): Result<List<String>> = runRequest { base ->
        val payload = storyJson.encodeToString(StoryCloseFriendsDto(friendIds = friendIds))
        val req = Request.Builder()
            .url("$base/api/stories/close-friends")
            .header("Authorization", "Bearer $token")
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        storyJson.decodeFromString<StoryCloseFriendsDto>(body).friendIds
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    private suspend fun <T> runRequest(block: suspend (String) -> T): Result<T> {
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        return withContext(Dispatchers.IO) {
            try {
                Result.success(block(base))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }
    }

    private fun encodeSegment(value: String): String {
        require(value.isNotBlank()) { "blank storyId" }
        return URLEncoder.encode(value.trim(), Charsets.UTF_8.name())
    }

    private fun StoryItemDto.toDomainOrNull(): Story? {
        val cleanId = id.trim()
        val cleanAuthorId = authorId.trim()
        if (cleanId.isEmpty() || cleanAuthorId.isEmpty() || text.isBlank()) return null
        val resolvedPrivacy = StoryPrivacy.entries.firstOrNull { it.name == privacy.trim().uppercase() }
            ?: StoryPrivacy.CONTACTS
        return Story(
            id = cleanId,
            authorId = cleanAuthorId,
            authorName = authorName.trim().ifEmpty { cleanAuthorId },
            authorAvatar = authorAvatar?.trim()?.takeIf { it.isNotEmpty() },
            text = text,
            caption = caption,
            backgroundPresetId = StoryBackgroundPreset.fromId(backgroundPresetId).id,
            privacy = resolvedPrivacy,
            createdAtMs = createdAtMs,
            expiresAtMs = expiresAtMs,
            viewCount = viewCount?.takeIf { it >= 0 },
        )
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val storyJson = Json { ignoreUnknownKeys = true }
    }
}
