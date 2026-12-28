package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryReactions
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.deleteStoryImage
import com.maodouchat.server.service.deleteStoryMedia
import com.maodouchat.server.service.deleteStoryVideo
import com.maodouchat.server.service.deleteStoryVoice
import com.maodouchat.server.service.listStaleStoryImageFiles
import com.maodouchat.server.service.listStaleStoryVideoFiles
import com.maodouchat.server.service.listStaleStoryVoiceFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.deleteWhere

private const val PURGE_BATCH_SIZE = 500

internal suspend fun StoryRepository.purgeExpiredStoriesImpl(nowMs: Long): Int =
    StoryRepository.storyImageLock.withLock {
        val expiredFilenames = mutableListOf<String>()
        val removed = serverTransaction {
            val expiredRows = Stories.select(Stories.id, Stories.mediaFilename)
                .where { Stories.expiresAt lessEq nowMs }
                .map { it[Stories.id] to it[Stories.mediaFilename] }
            if (expiredRows.isEmpty()) return@serverTransaction 0
            expiredRows.mapNotNullTo(expiredFilenames) { it.second?.takeIf(String::isNotBlank) }
            var deleted = 0
            expiredRows.map { it.first }.chunked(PURGE_BATCH_SIZE).forEach { batch ->
                StoryViews.deleteWhere { StoryViews.storyId inList batch }
                StoryReactions.deleteWhere { StoryReactions.storyId inList batch }
                deleted += Stories.deleteWhere { Stories.id inList batch }
            }
            deleted
        }
        if (expiredFilenames.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                expiredFilenames.distinct().forEach { filename ->
                    FileStorageService.deleteStoryMedia(filename)
                }
            }
        }
        removed
    }

internal suspend fun StoryRepository.deleteStaleUnreferencedImagesImpl(olderThan: Long): Int {
    val candidates = withContext(Dispatchers.IO) {
        FileStorageService.listStaleStoryImageFiles(olderThan)
    }
    var deleted = 0
    for (filename in candidates) {
        val removed = StoryRepository.storyImageLock.withLock {
            val unreferenced = serverTransaction {
                Stories.select(Stories.id)
                    .where { Stories.mediaFilename eq filename }
                    .limit(1)
                    .empty()
            }
            if (!unreferenced) return@withLock false
            withContext(Dispatchers.IO) {
                FileStorageService.deleteStoryImage(filename)
            }
        }
        if (removed) deleted += 1
    }
    return deleted
}

internal suspend fun StoryRepository.deleteStaleUnreferencedVideosImpl(olderThan: Long): Int {
    val candidates = withContext(Dispatchers.IO) {
        FileStorageService.listStaleStoryVideoFiles(olderThan)
    }
    var deleted = 0
    for (filename in candidates) {
        val removed = StoryRepository.storyImageLock.withLock {
            val unreferenced = serverTransaction {
                Stories.select(Stories.id)
                    .where { Stories.mediaFilename eq filename }
                    .limit(1)
                    .empty()
            }
            if (!unreferenced) return@withLock false
            withContext(Dispatchers.IO) {
                FileStorageService.deleteStoryVideo(filename)
            }
        }
        if (removed) deleted += 1
    }
    return deleted
}

internal suspend fun StoryRepository.deleteStaleUnreferencedVoicesImpl(olderThan: Long): Int {
    val candidates = withContext(Dispatchers.IO) {
        FileStorageService.listStaleStoryVoiceFiles(olderThan)
    }
    var deleted = 0
    for (filename in candidates) {
        val removed = StoryRepository.storyImageLock.withLock {
            val unreferenced = serverTransaction {
                Stories.select(Stories.id)
                    .where { Stories.mediaFilename eq filename }
                    .limit(1)
                    .empty()
            }
            if (!unreferenced) return@withLock false
            withContext(Dispatchers.IO) {
                FileStorageService.deleteStoryVoice(filename)
            }
        }
        if (removed) deleted += 1
    }
    return deleted
}
