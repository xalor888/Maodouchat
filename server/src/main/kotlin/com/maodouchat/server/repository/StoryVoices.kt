package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.SocialGraphService
import com.maodouchat.server.service.decodeValidatedStoryVoice
import com.maodouchat.server.service.deleteStoryVoice
import com.maodouchat.server.service.isOwnedStoryVoiceFilename
import com.maodouchat.server.service.isStoryVoiceFilename
import com.maodouchat.server.service.listOwnedStoryVoiceFiles
import com.maodouchat.server.service.saveValidatedStoryVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.slf4j.LoggerFactory

private val storyVoicesLog = LoggerFactory.getLogger(StoryRepository::class.java)

internal suspend fun StoryRepository.uploadStoryVoiceImpl(
    authorId: String,
    base64Data: String,
    durationMs: Long,
    nowMs: Long,
): StoryVoiceUploadResult {
    if (base64Data.isBlank()) return StoryVoiceUploadResult.Failed(StoryError.InvalidVoice)
    val validated = try {
        withContext(Dispatchers.IO) {
            FileStorageService.decodeValidatedStoryVoice(base64Data, requestedDurationMs = durationMs)
        }
    } catch (error: IllegalArgumentException) {
        storyVoicesLog.warn("Story voice upload rejected for user {}: {}", authorId, error.message)
        return StoryVoiceUploadResult.Failed(StoryError.InvalidVoice)
    }
    return StoryRepository.storyImageLock.withLock {
        val quotaError = serverTransaction {
            val authorActive = Users.select(Users.id)
                .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
                .forUpdate()
                .limit(1)
                .any()
            if (!authorActive) return@serverTransaction StoryError.Forbidden
            val activeCount = Stories.select(Stories.id)
                .where { (Stories.authorId eq authorId) and (Stories.expiresAt greater nowMs) }
                .count()
            if (activeCount >= StoryRepository.MAX_STORIES_PER_AUTHOR) {
                return@serverTransaction StoryError.LimitReached
            }
            val claimedFilenames = Stories.select(Stories.mediaFilename)
                .where { (Stories.authorId eq authorId) and Stories.mediaFilename.isNotNull() }
                .mapNotNullTo(hashSetOf()) { it[Stories.mediaFilename] }
            val unclaimedCount = FileStorageService.listOwnedStoryVoiceFiles(authorId)
                .count { it !in claimedFilenames }
            if (unclaimedCount >= StoryRepository.MAX_UNCLAIMED_STORY_VOICES_PER_USER) {
                return@serverTransaction StoryError.VoiceQuotaExceeded
            }
            null
        }
        if (quotaError != null) {
            return@withLock StoryVoiceUploadResult.Failed(quotaError)
        }
        val saved = withContext(Dispatchers.IO) {
            FileStorageService.saveValidatedStoryVoice(validated, authorId)
        }
        StoryVoiceUploadResult.Uploaded(saved)
    }
}

internal suspend fun StoryRepository.deleteUnclaimedStoryVoiceImpl(
    filename: String,
    userId: String,
): Boolean {
    if (!FileStorageService.isOwnedStoryVoiceFilename(filename, userId)) return false
    return StoryRepository.storyImageLock.withLock {
        val canDelete = serverTransaction {
            val ownerActive = Users.select(Users.id)
                .where { (Users.id eq userId) and Users.deletedAt.isNull() }
                .forUpdate()
                .limit(1)
                .any()
            if (!ownerActive) return@serverTransaction false
            Stories.select(Stories.id)
                .where { Stories.mediaFilename eq filename }
                .limit(1)
                .empty()
        }
        if (!canDelete) return@withLock false
        withContext(Dispatchers.IO) {
            FileStorageService.deleteStoryVoice(filename)
        }
    }
}

internal suspend fun StoryRepository.resolveViewableVoiceStoryImpl(
    filename: String,
    viewerId: String,
    nowMs: Long,
): StoryVoiceAccessResult {
    if (!FileStorageService.isStoryVoiceFilename(filename)) return StoryVoiceAccessResult.NotFound
    return serverTransaction {
        val row = Stories.selectAll()
            .where {
                (Stories.mediaFilename eq filename) and
                    (Stories.mediaType eq StoryRepository.MEDIA_TYPE_VOICE) and
                    (Stories.expiresAt greater nowMs)
            }
            .firstOrNull()
            ?: return@serverTransaction StoryVoiceAccessResult.NotFound
        val authorId = row[Stories.authorId]
        val authorActive = Users.select(Users.id)
            .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
            .limit(1)
            .any()
        if (!authorActive) return@serverTransaction StoryVoiceAccessResult.NotFound
        val storyId = row[Stories.id]
        if (authorId == viewerId) {
            return@serverTransaction StoryVoiceAccessResult.Allowed(storyId, filename)
        }
        val blockedIds = SocialGraphService.blockedEitherWayUserIds(viewerId)
        if (authorId in blockedIds) return@serverTransaction StoryVoiceAccessResult.Forbidden
        val privacy = row[Stories.privacy]
        val visible = when (privacy) {
            StoryRepository.PRIVACY_EVERYONE -> true
            StoryRepository.PRIVACY_CONTACTS -> authorId in SocialGraphService.contactIds(viewerId)
            StoryRepository.PRIVACY_CLOSE_FRIENDS -> StoryCloseFriends.select(StoryCloseFriends.friendId)
                .where { (StoryCloseFriends.ownerId eq authorId) and (StoryCloseFriends.friendId eq viewerId) }
                .limit(1)
                .any()
            StoryRepository.PRIVACY_ONLY_ME -> false
            else -> false
        }
        if (visible) StoryVoiceAccessResult.Allowed(storyId, filename) else StoryVoiceAccessResult.Forbidden
    }
}
