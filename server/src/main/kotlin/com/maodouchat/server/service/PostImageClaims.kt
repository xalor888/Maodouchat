package com.maodouchat.server.service

import com.maodouchat.server.db.PostImageClaims
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.repository.PostJson
import kotlinx.coroutines.sync.withLock
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll

// 图片占用（claim）管理：文件名→动态映射的查/建/回收。

internal suspend fun PostCommandService.findPostIdByImageFilename(filename: String): String? {
    if (filename.isBlank() || !filename.matches(safeImageFilenamePattern) || !filename.startsWith("post_")) return null
    return serverTransaction {
        findPostIdByImageFilenameInTx(filename)
    }
}

internal fun PostCommandService.findPostIdByImageFilenameInTx(filename: String): String? {
    if (filename.isBlank() || !filename.matches(safeImageFilenamePattern) || !filename.startsWith("post_")) return null
    imageFilenameToPostId[filename]?.let { cachedPostId ->
        val stillClaimed = Posts.select(Posts.imageUrls).where { Posts.id eq cachedPostId }.limit(1).firstOrNull()
            ?.let { row -> PostJson.decodeImageUrls(row[Posts.imageUrls]).any { it.substringAfterLast('/') == filename } } == true
        if (stillClaimed) return cachedPostId
        imageFilenameToPostId.remove(filename, cachedPostId)
    }
    val claimedPostId = PostImageClaims.select(PostImageClaims.postId)
        .where { PostImageClaims.filename eq filename }
        .limit(1)
        .firstOrNull()
        ?.get(PostImageClaims.postId)
    if (claimedPostId != null) {
        val stillHas = Posts.select(Posts.imageUrls)
            .where { Posts.id eq claimedPostId }
            .firstOrNull()
            ?.let { row -> PostJson.decodeImageUrls(row[Posts.imageUrls]).any { it.substringAfterLast('/') == filename } }
            ?: false
        if (stillHas) {
            cacheImageClaim(filename, claimedPostId)
            return claimedPostId
        }
        // 清理异常残留的占用条目，避免永久命中已删动态。
        PostImageClaims.deleteWhere { PostImageClaims.filename eq filename }
    }
    // 文件名是 URL 尾段；imageUrls 为 JSON 数组字符串，用 LIKE 收窄后再精确匹配
    val needle = "%$filename%"
    return Posts.select(Posts.id, Posts.imageUrls)
        .where { Posts.imageUrls like needle }
        .firstOrNull { row ->
            PostJson.decodeImageUrls(row[Posts.imageUrls]).any { url ->
                url.substringAfterLast("/") == filename
            }
        }
        ?.get(Posts.id)
        ?.also { postId -> cacheImageClaim(filename, postId) }
}

internal fun PostCommandService.cacheImageClaim(filename: String, postId: String) {
    synchronized(imageMetaCapacityLock) {
        if (imageFilenameToPostId.containsKey(filename) || imageFilenameToPostId.size < MAX_IMAGE_META_SIZE) {
            imageFilenameToPostId[filename] = postId
        }
    }
}

internal suspend fun PostCommandService.deleteUnclaimedPostImage(filename: String, userId: String): Boolean = imageClaimMutex.withLock {
    if (!FileStorageService.isOwnedPostImageFilename(filename, userId)) {
        return@withLock false
    }
    serverTransaction {
        val owner = Users.selectAll().where { Users.id eq userId }.forUpdate().firstOrNull()
            ?: return@serverTransaction false
        if (owner[Users.deletedAt] != null) return@serverTransaction false
        if (findPostIdByImageFilenameInTx(filename) != null) return@serverTransaction false
        FileStorageService.deletePostImage(filename)
    }
}

internal suspend fun PostCommandService.allReferencedImageFilenames(): Set<String> = serverTransaction {
    Posts.select(Posts.imageUrls).flatMapTo(linkedSetOf()) { row ->
        PostJson.decodeImageUrls(row[Posts.imageUrls]).map { it.substringAfterLast('/') }
    }
}

internal suspend fun PostCommandService.deleteStaleUnreferencedImages(olderThan: Long): Int {
    val candidates = FileStorageService.listStalePostImageFiles(olderThan)
    var deleted = 0
    candidates.forEach { filename ->
        val removed = imageClaimMutex.withLock {
            if (findPostIdByImageFilename(filename) == null) {
                FileStorageService.deletePostImage(filename)
            } else {
                false
            }
        }
        if (removed) deleted++
    }
    return deleted
}
