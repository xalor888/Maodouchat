package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryMediaType
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryReactionSummary
import com.maodouchat.domain.conversation.StoryStoreData
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.domain.conversation.StoryViewer
import com.maodouchat.domain.conversation.StoryViewersSnapshot
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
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
    val reactionCount: Int? = null,
    val myReaction: String? = null,
    val mediaType: String? = null,
    val imageUrl: String? = null,
    val mediaWidth: Int? = null,
    val mediaHeight: Int? = null,
    val voiceUrl: String? = null,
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

@Serializable
private data class StoryErrorResponseDto(
    val error: String = "",
    val code: String = "",
)

data class UploadedStoryVoice(
    val voiceUrl: String,
    val filename: String,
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
    suspend fun createStory(
        token: String,
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        imageUrl: String? = null,
        voiceUrl: String? = null,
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

internal fun mapStoryError(error: Throwable?): StoryValidationError {
    val apiError = error as? ApiException ?: return StoryValidationError.NETWORK_ERROR
    return when (apiError.serverCode) {
        "STORY_BLANK_TEXT" -> StoryValidationError.BLANK_TEXT
        "STORY_TEXT_TOO_LONG" -> StoryValidationError.TEXT_TOO_LONG
        "STORY_CAPTION_TOO_LONG" -> StoryValidationError.CAPTION_TOO_LONG
        "STORY_INVALID_EXPIRY" -> StoryValidationError.INVALID_EXPIRY
        "STORY_INVALID_PRIVACY" -> StoryValidationError.INVALID_PRIVACY
        "STORY_INVALID_IMAGE" -> StoryValidationError.INVALID_IMAGE
        "STORY_IMAGE_CONFLICT" -> StoryValidationError.IMAGE_CONFLICT
        "STORY_IMAGE_QUOTA_EXCEEDED" -> StoryValidationError.IMAGE_QUOTA_EXCEEDED
        "STORY_INVALID_VOICE" -> StoryValidationError.INVALID_VOICE
        "STORY_VOICE_CONFLICT" -> StoryValidationError.VOICE_CONFLICT
        "STORY_VOICE_QUOTA_EXCEEDED" -> StoryValidationError.VOICE_QUOTA_EXCEEDED
        "STORY_INVALID_REACTION" -> StoryValidationError.INVALID_REACTION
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
    private val executeStreaming: suspend (Request) -> Response = { req ->
        ApiService.executeStreamingWithRefresh(req)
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

    override suspend fun uploadStoryImage(
        token: String,
        base64Data: String,
    ): Result<UploadedStoryImage> = runRequest { base ->
        val payload = storyJson.encodeToString(UploadStoryImageBody(base64Data = base64Data))
        val req = Request.Builder()
            .url("$base/api/stories/images")
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        val dto = storyJson.decodeFromString<UploadStoryImageDto>(body)
        val normalizedUrl = StoryPolicy.normalizeImageUrl(dto.imageUrl)
            ?: throw SerializationException("invalid story image url")
        val cleanFilename = dto.filename.trim()
        if (cleanFilename.isEmpty() || '/' in cleanFilename || ".." in cleanFilename) {
            throw SerializationException("invalid story image filename")
        }
        UploadedStoryImage(
            imageUrl = normalizedUrl,
            filename = cleanFilename,
            width = dto.width.coerceAtLeast(0),
            height = dto.height.coerceAtLeast(0),
            sizeBytes = dto.sizeBytes.coerceAtLeast(0L),
        )
    }

    override suspend fun deleteStoryImage(token: String, filename: String): Result<Unit> = runRequest { base ->
        val cleanFilename = filename.trim()
        require(cleanFilename.isNotEmpty() && '/' !in cleanFilename && '\\' !in cleanFilename && ".." !in cleanFilename) {
            "invalid story image filename"
        }
        val encodedFilename = encodeSegment(cleanFilename)
        val req = Request.Builder()
            .url("$base/api/stories/images/$encodedFilename")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        execute(req).getOrThrow()
    }

    override suspend fun uploadStoryVoice(
        token: String,
        base64Data: String,
        durationMs: Long,
    ): Result<UploadedStoryVoice> = runRequest { base ->
        val payload = storyJson.encodeToString(
            UploadStoryVoiceBody(base64Data = base64Data, durationMs = durationMs.coerceAtLeast(0L)),
        )
        val req = Request.Builder()
            .url("$base/api/stories/voices")
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        val dto = storyJson.decodeFromString<UploadStoryVoiceDto>(body)
        val normalizedUrl = StoryPolicy.normalizeVoiceUrl(dto.voiceUrl)
            ?: throw SerializationException("invalid story voice url")
        val cleanFilename = dto.filename.trim()
        if (cleanFilename.isEmpty() || '/' in cleanFilename || '\\' in cleanFilename || ".." in cleanFilename) {
            throw SerializationException("invalid story voice filename")
        }
        val normalizedDuration = StoryPolicy.normalizeVoiceDurationMs(dto.durationMs)
            ?: throw SerializationException("invalid story voice duration")
        UploadedStoryVoice(
            voiceUrl = normalizedUrl,
            filename = cleanFilename,
            durationMs = normalizedDuration,
            sizeBytes = dto.sizeBytes.coerceAtLeast(0L),
        )
    }

    override suspend fun deleteStoryVoice(token: String, filename: String): Result<Unit> = runRequest { base ->
        val cleanFilename = filename.trim()
        require(cleanFilename.isNotEmpty() && '/' !in cleanFilename && '\\' !in cleanFilename && ".." !in cleanFilename) {
            "invalid story voice filename"
        }
        val encodedFilename = encodeSegment(cleanFilename)
        val req = Request.Builder()
            .url("$base/api/stories/voices/$encodedFilename")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        execute(req).getOrThrow()
    }

    override suspend fun downloadStoryVoice(
        token: String,
        voiceUrl: String,
        target: File,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val normalizedUrl = StoryPolicy.normalizeVoiceUrl(voiceUrl)
            ?: return@withContext Result.failure(
                ApiException(
                    kind = ApiFailureKind.INVALID_RESPONSE,
                    serverCode = "STORY_INVALID_VOICE",
                    serverMessage = "invalid story voice url",
                ),
            )
        val parentDir = target.parentFile
        if (parentDir != null && !parentDir.isDirectory && !parentDir.mkdirs()) {
            return@withContext Result.failure(IllegalStateException("failed to create story voice cache dir"))
        }
        val tempFile = File(parentDir, "${target.name}.tmp")
        try {
            runCatching { tempFile.delete() }
            val requestBuilder = Request.Builder()
                .url(normalizedUrl)
                .get()
            val base = baseUrl().trimEnd('/')
            if (token.isNotBlank() && MediaDownloadOriginPolicy.shouldAttachBearer(normalizedUrl, base)) {
                requestBuilder.addHeader("Authorization", "Bearer $token")
            }
            executeStreaming(requestBuilder.build()).use { response ->
                if (!response.isSuccessful) {
                    val errorBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                    val parsed = runCatching {
                        storyJson.decodeFromString<StoryErrorResponseDto>(errorBody)
                    }.getOrNull()
                    throw ApiException(
                        kind = ApiFailureKind.HTTP,
                        statusCode = response.code,
                        serverMessage = parsed?.error?.takeIf { it.isNotBlank() } ?: errorBody.takeIf { it.isNotBlank() },
                        serverCode = parsed?.code?.takeIf { it.isNotBlank() },
                    )
                }
                val body = response.body ?: throw ApiException(
                    kind = ApiFailureKind.INVALID_RESPONSE,
                    serverCode = "STORY_INVALID_VOICE",
                    serverMessage = "story_voice_body_missing",
                )
                val maxBytes = StoryPolicy.MAX_VOICE_BYTES.toLong()
                if (body.contentLength() > maxBytes) {
                    throw ApiException(
                        kind = ApiFailureKind.INVALID_RESPONSE,
                        serverCode = "STORY_INVALID_VOICE",
                        serverMessage = "story_voice_too_large",
                    )
                }
                var copied = 0L
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            copied += read
                            if (copied > maxBytes) {
                                throw ApiException(
                                    kind = ApiFailureKind.INVALID_RESPONSE,
                                    serverCode = "STORY_INVALID_VOICE",
                                    serverMessage = "story_voice_too_large",
                                )
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
                if (copied <= 0L) {
                    throw ApiException(
                        kind = ApiFailureKind.INVALID_RESPONSE,
                        serverCode = "STORY_INVALID_VOICE",
                        serverMessage = "story_voice_empty",
                    )
                }
            }
            if (target.exists()) runCatching { target.delete() }
            if (!tempFile.renameTo(target)) {
                tempFile.copyTo(target, overwrite = true)
                runCatching { tempFile.delete() }
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            runCatching { tempFile.delete() }
            throw cancelled
        } catch (failure: Exception) {
            runCatching { tempFile.delete() }
            Result.failure(failure)
        }
    }

    override suspend fun createStory(
        token: String,
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        imageUrl: String?,
        voiceUrl: String?,
    ): Result<Story> = runRequest { base ->
        val payload = storyJson.encodeToString(
            CreateStoryBody(
                text = text,
                caption = caption,
                backgroundPresetId = backgroundPresetId,
                privacy = privacy.name,
                ttlHours = ttlHours,
                imageUrl = imageUrl?.trim()?.takeIf { it.isNotEmpty() },
                voiceUrl = voiceUrl?.trim()?.takeIf { it.isNotEmpty() },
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

    override suspend fun listStoryViewers(
        token: String,
        storyId: String,
        limit: Int,
    ): Result<StoryViewersSnapshot> = runRequest { base ->
        val encodedId = encodeSegment(storyId)
        val safeLimit = limit.coerceIn(1, StoryPolicy.MAX_VIEWERS_LIST_LIMIT)
        val req = Request.Builder()
            .url("$base/api/stories/$encodedId/viewers?limit=$safeLimit")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val body = execute(req).getOrThrow()
        val dto = storyJson.decodeFromString<StoryViewersDto>(body)
        dto.toDomain(fallbackStoryId = storyId.trim())
    }

    override suspend fun setReaction(
        token: String,
        storyId: String,
        emoji: String,
    ): Result<String?> = runRequest { base ->
        val normalized = StoryPolicy.normalizeReaction(emoji)
            ?: throw IllegalArgumentException("invalid story reaction")
        val encodedId = encodeSegment(storyId)
        val payload = storyJson.encodeToString(UpdateStoryReactionBody(emoji = normalized))
        val req = Request.Builder()
            .url("$base/api/stories/$encodedId/reaction")
            .header("Authorization", "Bearer $token")
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        val dto = storyJson.decodeFromString<StoryReactionAckDto>(body)
        if (!dto.ok) throw SerializationException("invalid story reaction response")
        StoryPolicy.normalizeReaction(dto.myReaction)
    }

    override suspend fun removeReaction(
        token: String,
        storyId: String,
    ): Result<String?> = runRequest { base ->
        val encodedId = encodeSegment(storyId)
        val req = Request.Builder()
            .url("$base/api/stories/$encodedId/reaction")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        val body = execute(req).getOrThrow()
        val dto = storyJson.decodeFromString<StoryReactionAckDto>(body)
        if (!dto.ok) throw SerializationException("invalid story reaction response")
        StoryPolicy.normalizeReaction(dto.myReaction)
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
        val normalizedImageUrl = StoryPolicy.normalizeImageUrl(imageUrl)
        val normalizedVoiceUrl = StoryPolicy.normalizeVoiceUrl(voiceUrl)
        val normalizedType = mediaType?.trim()?.uppercase().orEmpty()
        val preferVoice = normalizedVoiceUrl != null &&
            (normalizedImageUrl == null || normalizedType == StoryMediaType.VOICE.name)
        val resolvedImageUrl = if (preferVoice) null else normalizedImageUrl
        val resolvedVoiceUrl = if (preferVoice) normalizedVoiceUrl else null
        if (
            cleanId.isEmpty() ||
            cleanAuthorId.isEmpty() ||
            (text.isBlank() && resolvedImageUrl == null && resolvedVoiceUrl == null)
        ) {
            return null
        }
        val resolvedMediaType = when {
            resolvedVoiceUrl != null -> StoryMediaType.VOICE
            resolvedImageUrl != null -> StoryMediaType.IMAGE
            else -> null
        }
        val hasValidDimensions = resolvedImageUrl != null && (mediaWidth ?: 0) > 0 && (mediaHeight ?: 0) > 0
        val resolvedDurationMs = if (resolvedVoiceUrl != null) {
            mediaDurationMs?.takeIf { it in 1L..StoryPolicy.MAX_VOICE_DURATION_MS }
        } else {
            null
        }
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
            mediaType = resolvedMediaType,
            imageUrl = resolvedImageUrl,
            mediaWidth = if (hasValidDimensions) mediaWidth else null,
            mediaHeight = if (hasValidDimensions) mediaHeight else null,
            voiceUrl = resolvedVoiceUrl,
            mediaDurationMs = resolvedDurationMs,
            reactionCount = reactionCount?.takeIf { it >= 0 },
            myReaction = StoryPolicy.normalizeReaction(myReaction),
        )
    }

    private fun StoryViewersDto.toDomain(fallbackStoryId: String): StoryViewersSnapshot {
        val cleanViewers = viewers.mapNotNull { item ->
            val cleanUserId = item.userId.trim()
            if (cleanUserId.isEmpty()) return@mapNotNull null
            StoryViewer(
                userId = cleanUserId,
                name = item.name.trim().ifEmpty { cleanUserId },
                avatar = item.avatar?.trim()?.takeIf { it.isNotEmpty() },
                viewedAtMs = item.viewedAtMs.coerceAtLeast(0L),
                reaction = StoryPolicy.normalizeReaction(item.reaction),
                reactedAtMs = item.reactedAtMs?.takeIf { it > 0L },
            )
        }
        val cleanSummaries = reactionCounts.mapNotNull { item ->
            val emoji = StoryPolicy.normalizeReaction(item.emoji) ?: return@mapNotNull null
            if (item.count <= 0) return@mapNotNull null
            StoryReactionSummary(emoji = emoji, count = item.count)
        }
        return StoryViewersSnapshot(
            storyId = storyId.trim().ifEmpty { fallbackStoryId },
            viewCount = viewCount.coerceAtLeast(0),
            reactionCount = reactionCount.coerceAtLeast(0),
            reactionCounts = cleanSummaries,
            viewers = cleanViewers,
            hasMore = hasMore,
        )
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val storyJson = Json { ignoreUnknownKeys = true }
    }
}
