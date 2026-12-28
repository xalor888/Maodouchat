package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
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
import com.maodouchat.domain.messaging.ApiHttpErrors
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Response

internal val storyApiJson: Json = Json { ignoreUnknownKeys = true }

@Serializable
private data class StoryCodeOnlyErrorDto(
    val error: String = "",
    val code: String = "",
)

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
        "STORY_INVALID_VIDEO" -> StoryValidationError.INVALID_VIDEO
        "STORY_VIDEO_CONFLICT" -> StoryValidationError.VIDEO_CONFLICT
        "STORY_VIDEO_QUOTA_EXCEEDED" -> StoryValidationError.VIDEO_QUOTA_EXCEEDED
        "STORY_VIDEO_TOO_LARGE" -> StoryValidationError.VIDEO_TOO_LARGE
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
            413 -> StoryValidationError.VIDEO_TOO_LARGE
            429 -> StoryValidationError.RATE_LIMITED
            503 -> StoryValidationError.MAINTENANCE
            else -> StoryValidationError.NETWORK_ERROR
        }
    }
}

internal fun mapStoryReportError(error: Throwable?): StoryValidationError {
    val apiError = error as? ApiException ?: return StoryValidationError.NETWORK_ERROR
    val msg = apiError.serverMessage.orEmpty()
    return when {
        apiError.serverCode == "RATE_LIMITED" || apiError.statusCode == 429 -> StoryValidationError.RATE_LIMITED
        apiError.serverCode == "MAINTENANCE" || apiError.statusCode == 503 -> StoryValidationError.MAINTENANCE
        msg == "block_report_disabled" -> StoryValidationError.REPORT_DISABLED
        apiError.statusCode == 403 -> StoryValidationError.FORBIDDEN
        apiError.statusCode == 404 || msg.contains("不存在") || msg.contains("已过期") -> StoryValidationError.NOT_FOUND
        msg.contains("无权") || msg.contains("不能举报自己") -> StoryValidationError.FORBIDDEN
        apiError.statusCode == 400 -> StoryValidationError.REPORT_FAILED
        else -> StoryValidationError.NETWORK_ERROR
    }
}

internal fun parseStoryHttpError(response: Response, errorBody: String): ApiException {
    val mapped = ApiHttpErrors.apiExceptionFromHttp(
        statusCode = response.code,
        body = errorBody,
        retryAfterHeader = response.header("Retry-After"),
        url = response.request.url.toString(),
    )
    val fallback = if (mapped.serverCode == null && mapped.serverMessage == null) {
        runCatching { storyApiJson.decodeFromString<StoryCodeOnlyErrorDto>(errorBody) }.getOrNull()
    } else {
        null
    }
    return ApiException(
        kind = mapped.kind,
        statusCode = mapped.statusCode,
        serverMessage = (mapped.serverMessage ?: fallback?.error)?.takeIf { it.isNotBlank() },
        serverCode = (mapped.serverCode ?: fallback?.code)?.takeIf { it.isNotBlank() },
        requestMayHaveReachedServer = mapped.requestMayHaveReachedServer,
        retryAfterSeconds = mapped.retryAfterSeconds,
        boundDeviceId = mapped.boundDeviceId,
    )
}

internal fun isSafeStoryMediaFilename(filename: String): Boolean =
    filename.isNotEmpty() &&
        ".." !in filename &&
        filename.none { it == '/' || it == '\\' || it.code < 0x20 }

internal fun normalizeStoryFriendIds(friendIds: List<String>): List<String> =
    friendIds
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

internal fun UploadStoryImageDto.toUploadedImage(): UploadedStoryImage {
    val normalizedUrl = StoryPolicy.normalizeImageUrl(imageUrl)
        ?: throw SerializationException("invalid story image url")
    val cleanFilename = filename.trim()
    if (!isSafeStoryMediaFilename(cleanFilename)) {
        throw SerializationException("invalid story image filename")
    }
    return UploadedStoryImage(
        imageUrl = normalizedUrl,
        filename = cleanFilename,
        width = width.coerceAtLeast(0),
        height = height.coerceAtLeast(0),
        sizeBytes = sizeBytes.coerceAtLeast(0L),
    )
}

internal fun UploadStoryVoiceDto.toUploadedVoice(): UploadedStoryVoice {
    val normalizedUrl = StoryPolicy.normalizeVoiceUrl(voiceUrl)
        ?: throw SerializationException("invalid story voice url")
    val cleanFilename = filename.trim()
    if (!isSafeStoryMediaFilename(cleanFilename)) {
        throw SerializationException("invalid story voice filename")
    }
    val normalizedDuration = StoryPolicy.normalizeVoiceDurationMs(durationMs)
        ?: throw SerializationException("invalid story voice duration")
    return UploadedStoryVoice(
        voiceUrl = normalizedUrl,
        filename = cleanFilename,
        durationMs = normalizedDuration,
        sizeBytes = sizeBytes.coerceAtLeast(0L),
    )
}

internal fun UploadStoryVideoDto.toUploadedVideo(): UploadedStoryVideo {
    val normalizedUrl = StoryPolicy.normalizeVideoUrl(videoUrl)
        ?: throw SerializationException("invalid story video url")
    val cleanFilename = filename.trim()
    if (!isSafeStoryMediaFilename(cleanFilename)) {
        throw SerializationException("invalid story video filename")
    }
    val normalizedDuration = StoryPolicy.normalizeVideoDurationMs(durationMs)
        ?: throw SerializationException("invalid story video duration")
    return UploadedStoryVideo(
        videoUrl = normalizedUrl,
        filename = cleanFilename,
        width = width.coerceAtLeast(0),
        height = height.coerceAtLeast(0),
        durationMs = normalizedDuration,
        sizeBytes = sizeBytes.coerceAtLeast(0L),
    )
}

internal fun StoriesFeedDto.toDomain(): StoryFeedSnapshot {
    val domainStories = stories.mapNotNull { it.toDomainOrNull() }
    val viewedIds = viewedStoryIds
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toMutableSet()
    stories.forEach { item ->
        val cleanId = item.id.trim()
        if (item.viewed && cleanId.isNotEmpty()) viewedIds += cleanId
    }
    return StoryFeedSnapshot(
        data = StoryStoreData(stories = domainStories, viewedStoryIds = viewedIds),
        serverTimeMs = serverTimeMs,
    )
}

internal fun StoryItemDto.toDomainOrNull(): Story? {
    val cleanId = id.trim()
    val cleanAuthorId = authorId.trim()
    val normalizedImageUrl = StoryPolicy.normalizeImageUrl(imageUrl)
    val normalizedVoiceUrl = StoryPolicy.normalizeVoiceUrl(voiceUrl)
    val normalizedVideoUrl = StoryPolicy.normalizeVideoUrl(videoUrl)
    val normalizedType = mediaType?.trim()?.uppercase().orEmpty()
    val preferredType = StoryMediaType.entries.firstOrNull { it.name == normalizedType }
    val resolvedMediaType = StoryPolicy.resolveExclusiveMediaType(
        preferred = preferredType,
        hasImage = normalizedImageUrl != null,
        hasVoice = normalizedVoiceUrl != null,
        hasVideo = normalizedVideoUrl != null,
    )
    val resolvedImageUrl = if (resolvedMediaType == StoryMediaType.IMAGE) normalizedImageUrl else null
    val resolvedVoiceUrl = if (resolvedMediaType == StoryMediaType.VOICE) normalizedVoiceUrl else null
    val resolvedVideoUrl = if (resolvedMediaType == StoryMediaType.VIDEO) normalizedVideoUrl else null
    if (
        cleanId.isEmpty() ||
        cleanAuthorId.isEmpty() ||
        (text.isBlank() && resolvedImageUrl == null && resolvedVoiceUrl == null && resolvedVideoUrl == null)
    ) {
        return null
    }
    val hasValidDimensions = (resolvedImageUrl != null || resolvedVideoUrl != null) &&
        (mediaWidth ?: 0) > 0 &&
        (mediaHeight ?: 0) > 0
    val resolvedDurationMs = when (resolvedMediaType) {
        StoryMediaType.VOICE -> mediaDurationMs?.takeIf { it in 1L..StoryPolicy.MAX_VOICE_DURATION_MS }
        StoryMediaType.VIDEO -> mediaDurationMs?.takeIf { it in 1L..StoryPolicy.MAX_VIDEO_DURATION_MS }
        StoryMediaType.IMAGE,
        null -> null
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
        videoUrl = resolvedVideoUrl,
        mediaDurationMs = resolvedDurationMs,
        reactionCount = reactionCount?.takeIf { it >= 0 },
        myReaction = StoryPolicy.normalizeReaction(myReaction),
    )
}

internal fun StoryViewersDto.toDomain(fallbackStoryId: String): StoryViewersSnapshot {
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
