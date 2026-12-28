package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryReactions
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.StoryItemResponse
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.SocialGraphService
import com.maodouchat.server.service.deleteStoryMedia
import com.maodouchat.server.service.isUniqueViolation
import com.maodouchat.server.service.resolveFile
import com.maodouchat.server.service.resolveOwnedStoryImageMetadata
import com.maodouchat.server.service.resolveOwnedStoryVideoMetadata
import com.maodouchat.server.service.resolveOwnedStoryVoiceMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.util.UUID

internal suspend fun StoryRepository.createStoryImpl(
    authorId: String,
    text: String,
    caption: String,
    backgroundPresetId: String,
    privacy: String,
    ttlHours: Int,
    nowMs: Long,
    imageUrl: String?,
    voiceUrl: String?,
    videoUrl: String?,
): StoryCreateResult {
    val cleanImageUrl = imageUrl?.trim()?.takeIf { it.isNotEmpty() }
    val cleanVoiceUrl = voiceUrl?.trim()?.takeIf { it.isNotEmpty() }
    val cleanVideoUrl = videoUrl?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanVideoUrl != null && (cleanImageUrl != null || cleanVoiceUrl != null)) {
        return StoryCreateResult.Failed(StoryError.InvalidVideo)
    }
    if (cleanImageUrl != null && cleanVoiceUrl != null) {
        return StoryCreateResult.Failed(StoryError.InvalidVoice)
    }
    val normalizedText = StoryRepository.normalizeText(text)
    if (normalizedText.isEmpty() && cleanImageUrl == null && cleanVoiceUrl == null && cleanVideoUrl == null) {
        return StoryCreateResult.Failed(StoryError.BlankText)
    }
    if (normalizedText.length > StoryRepository.MAX_TEXT_LENGTH) return StoryCreateResult.Failed(StoryError.TextTooLong)
    val normalizedCaption = StoryRepository.normalizeCaption(caption)
    if (normalizedCaption.length > StoryRepository.MAX_CAPTION_LENGTH) {
        return StoryCreateResult.Failed(StoryError.CaptionTooLong)
    }
    if (ttlHours !in StoryRepository.TTL_HOUR_PRESETS) return StoryCreateResult.Failed(StoryError.InvalidExpiry)
    val normalizedPrivacy = StoryRepository.normalizePrivacy(privacy)
        ?: return StoryCreateResult.Failed(StoryError.InvalidPrivacy)
    val normalizedPreset = StoryRepository.normalizeBackgroundPreset(backgroundPresetId)
    val imageMetadata = if (cleanImageUrl != null) {
        withContext(Dispatchers.IO) {
            FileStorageService.resolveOwnedStoryImageMetadata(cleanImageUrl, authorId)
        } ?: return StoryCreateResult.Failed(StoryError.InvalidImage)
    } else {
        null
    }
    val voiceMetadata = if (cleanVoiceUrl != null) {
        withContext(Dispatchers.IO) {
            FileStorageService.resolveOwnedStoryVoiceMetadata(cleanVoiceUrl, authorId)
        } ?: return StoryCreateResult.Failed(StoryError.InvalidVoice)
    } else {
        null
    }
    val videoMetadata = if (cleanVideoUrl != null) {
        withContext(Dispatchers.IO) {
            FileStorageService.resolveOwnedStoryVideoMetadata(cleanVideoUrl, authorId)
        } ?: return StoryCreateResult.Failed(StoryError.InvalidVideo)
    } else {
        null
    }
    val claimedFilename = imageMetadata?.filename ?: voiceMetadata?.filename ?: videoMetadata?.filename

    val insertBlock: suspend () -> StoryCreateResult = {
        try {
            serverTransaction {
                val authorRow = Users.select(Users.id, Users.name, Users.avatar)
                    .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
                    .forUpdate()
                    .firstOrNull()
                    ?: return@serverTransaction StoryCreateResult.Failed(StoryError.Forbidden)

                val activeCount = Stories.select(Stories.id)
                    .where { (Stories.authorId eq authorId) and (Stories.expiresAt greater nowMs) }
                    .count()
                if (activeCount >= StoryRepository.MAX_STORIES_PER_AUTHOR) {
                    return@serverTransaction StoryCreateResult.Failed(StoryError.LimitReached)
                }
                if (claimedFilename != null) {
                    val invalidError = when {
                        videoMetadata != null -> StoryError.InvalidVideo
                        voiceMetadata != null -> StoryError.InvalidVoice
                        else -> StoryError.InvalidImage
                    }
                    val conflictError = when {
                        videoMetadata != null -> StoryError.VideoConflict
                        voiceMetadata != null -> StoryError.VoiceConflict
                        else -> StoryError.ImageConflict
                    }
                    if (FileStorageService.resolveFile("stories", claimedFilename)?.isFile != true) {
                        return@serverTransaction StoryCreateResult.Failed(invalidError)
                    }
                    val alreadyClaimed = Stories.select(Stories.id)
                        .where { Stories.mediaFilename eq claimedFilename }
                        .limit(1)
                        .any()
                    if (alreadyClaimed) {
                        return@serverTransaction StoryCreateResult.Failed(conflictError)
                    }
                }

                val storyId = idGenerator().trim().ifEmpty { UUID.randomUUID().toString() }
                val expiresAtMs = nowMs + ttlHours * StoryRepository.HOUR_MS
                val resolvedMediaType = when {
                    videoMetadata != null -> StoryRepository.MEDIA_TYPE_VIDEO
                    voiceMetadata != null -> StoryRepository.MEDIA_TYPE_VOICE
                    imageMetadata != null -> StoryRepository.MEDIA_TYPE_IMAGE
                    else -> null
                }
                Stories.insert {
                    it[Stories.id] = storyId
                    it[Stories.authorId] = authorId
                    it[Stories.text] = normalizedText
                    it[Stories.caption] = normalizedCaption
                    it[Stories.backgroundPresetId] = normalizedPreset
                    it[Stories.privacy] = normalizedPrivacy
                    it[Stories.mediaType] = resolvedMediaType
                    it[Stories.mediaUrl] = imageMetadata?.imageUrl ?: voiceMetadata?.voiceUrl ?: videoMetadata?.videoUrl
                    it[Stories.mediaFilename] = claimedFilename
                    it[Stories.mediaWidth] = imageMetadata?.width ?: videoMetadata?.width
                    it[Stories.mediaHeight] = imageMetadata?.height ?: videoMetadata?.height
                    it[Stories.mediaDurationMs] = voiceMetadata?.durationMs ?: videoMetadata?.durationMs
                    it[Stories.createdAt] = nowMs
                    it[Stories.expiresAt] = expiresAtMs
                }

                val response = StoryItemResponse(
                    id = storyId,
                    authorId = authorId,
                    authorName = authorRow[Users.name].ifBlank { authorId },
                    authorAvatar = authorRow[Users.avatar]?.takeIf { it.isNotBlank() },
                    text = normalizedText,
                    caption = normalizedCaption,
                    backgroundPresetId = normalizedPreset,
                    privacy = normalizedPrivacy,
                    createdAtMs = nowMs,
                    expiresAtMs = expiresAtMs,
                    viewed = false,
                    viewCount = 0,
                    reactionCount = 0,
                    myReaction = null,
                    mediaType = resolvedMediaType,
                    imageUrl = imageMetadata?.imageUrl,
                    mediaWidth = imageMetadata?.width ?: videoMetadata?.width,
                    mediaHeight = imageMetadata?.height ?: videoMetadata?.height,
                    voiceUrl = voiceMetadata?.voiceUrl,
                    videoUrl = videoMetadata?.videoUrl,
                    mediaDurationMs = voiceMetadata?.durationMs ?: videoMetadata?.durationMs,
                )
                StoryCreateResult.Created(
                    story = response,
                    audience = StoryBroadcastAudience(authorId = authorId, privacy = normalizedPrivacy),
                )
            }
        } catch (conflict: ExposedSQLException) {
            if (claimedFilename != null && isUniqueViolation(conflict)) {
                StoryCreateResult.Failed(
                    when {
                        videoMetadata != null -> StoryError.VideoConflict
                        voiceMetadata != null -> StoryError.VoiceConflict
                        else -> StoryError.ImageConflict
                    },
                )
            } else {
                throw conflict
            }
        }
    }

    return if (claimedFilename != null) {
        StoryRepository.storyImageLock.withLock { insertBlock() }
    } else {
        insertBlock()
    }
}

internal suspend fun StoryRepository.updatePrivacyImpl(
    storyId: String,
    actorId: String,
    privacy: String,
    nowMs: Long,
): StoryUpdatePrivacyResult {
    val normalizedPrivacy = StoryRepository.normalizePrivacy(privacy)
        ?: return StoryUpdatePrivacyResult.Failed(StoryError.InvalidPrivacy)
    return serverTransaction {
        val row = Stories.selectAll()
            .where { (Stories.id eq storyId) and (Stories.expiresAt greater nowMs) }
            .forUpdate()
            .firstOrNull()
            ?: return@serverTransaction StoryUpdatePrivacyResult.Failed(StoryError.NotFound)
        val authorId = row[Stories.authorId]
        if (authorId != actorId) {
            return@serverTransaction StoryUpdatePrivacyResult.Failed(StoryError.Forbidden)
        }
        val authorRow = Users.select(Users.id, Users.name, Users.avatar)
            .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
            .firstOrNull()
            ?: return@serverTransaction StoryUpdatePrivacyResult.Failed(StoryError.NotFound)
        val previousPrivacy = row[Stories.privacy]
        val previousCloseFriends = if (previousPrivacy == StoryRepository.PRIVACY_CLOSE_FRIENDS) {
            loadCloseFriendIdsInTx(authorId)
        } else {
            null
        }
        Stories.update({ Stories.id eq storyId }) {
            it[Stories.privacy] = normalizedPrivacy
        }
        val viewed = StoryViews.select(StoryViews.viewerId)
            .where { (StoryViews.storyId eq storyId) and (StoryViews.viewerId eq actorId) }
            .limit(1)
            .any()
        val blockedIds = SocialGraphService.blockedEitherWayUserIds(authorId)
        val (viewCountsByStoryId, reactionCountsByStoryId) = loadOwnStoryEngagementCountsInTx(
            ownerId = authorId,
            ownStoryIds = listOf(storyId),
            blockedIds = blockedIds,
        )
        val response = row.toStoryItemResponse(
            authorName = authorRow[Users.name].ifBlank { authorId },
            authorAvatar = authorRow[Users.avatar]?.takeIf { it.isNotBlank() },
            viewed = viewed,
            viewCount = viewCountsByStoryId[storyId] ?: 0,
            reactionCount = reactionCountsByStoryId[storyId] ?: 0,
            myReaction = null,
            privacyOverride = normalizedPrivacy,
        )
        val nextCloseFriends = if (normalizedPrivacy == StoryRepository.PRIVACY_CLOSE_FRIENDS) {
            previousCloseFriends ?: loadCloseFriendIdsInTx(authorId)
        } else {
            null
        }
        StoryUpdatePrivacyResult.Updated(
            story = response,
            previousAudience = StoryBroadcastAudience(
                authorId = authorId,
                privacy = previousPrivacy,
                closeFriendIdsOverride = previousCloseFriends,
            ),
            nextAudience = StoryBroadcastAudience(
                authorId = authorId,
                privacy = normalizedPrivacy,
                closeFriendIdsOverride = nextCloseFriends,
            ),
        )
    }
}

internal suspend fun StoryRepository.deleteStoryImpl(
    storyId: String,
    actorId: String,
    nowMs: Long,
): StoryDeleteResult = StoryRepository.storyImageLock.withLock {
    var mediaFilenameToDelete: String? = null
    val result = serverTransaction {
        val row = Stories.selectAll()
            .where { (Stories.id eq storyId) and (Stories.expiresAt greater nowMs) }
            .forUpdate()
            .firstOrNull()
            ?: return@serverTransaction StoryDeleteResult.Failed(StoryError.NotFound)
        val authorId = row[Stories.authorId]
        if (authorId != actorId) {
            return@serverTransaction StoryDeleteResult.Failed(StoryError.Forbidden)
        }
        val privacy = row[Stories.privacy]
        mediaFilenameToDelete = row[Stories.mediaFilename]
        val closeFriends = if (privacy == StoryRepository.PRIVACY_CLOSE_FRIENDS) {
            loadCloseFriendIdsInTx(authorId)
        } else {
            null
        }
        StoryViews.deleteWhere { StoryViews.storyId eq storyId }
        StoryReactions.deleteWhere { StoryReactions.storyId eq storyId }
        Stories.deleteWhere { Stories.id eq storyId }
        StoryDeleteResult.Deleted(
            storyId = storyId,
            audience = StoryBroadcastAudience(
                authorId = authorId,
                privacy = privacy,
                closeFriendIdsOverride = closeFriends,
            ),
        )
    }
    val filename = mediaFilenameToDelete
    if (result is StoryDeleteResult.Deleted && !filename.isNullOrBlank()) {
        withContext(Dispatchers.IO) {
            FileStorageService.deleteStoryMedia(filename)
        }
    }
    result
}
