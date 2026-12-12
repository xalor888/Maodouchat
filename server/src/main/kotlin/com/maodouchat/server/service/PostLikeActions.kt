package com.maodouchat.server.service

import com.maodouchat.server.db.PostLikes
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.repository.PostVisibility
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll

// 动态点赞：幂等写；PG/H2 下同事务 catch 唯一约束冲突会 abort 整事务，冲突时外层重读。
suspend fun PostInteractionService.likePost(postId: String, userId: String): Boolean {
    return try {
        serverTransaction {
            if (!PostVisibility.canViewInTransaction(postId, userId, lockPost = true)) return@serverTransaction false
            val exists = !PostLikes.selectAll()
                .where { (PostLikes.postId eq postId) and (PostLikes.userId eq userId) }
                .empty()
            if (!exists) {
                PostLikes.insert {
                    it[PostLikes.postId] = postId
                    it[PostLikes.userId] = userId
                    it[createdAt] = System.currentTimeMillis()
                }
            }
            true
        }
    } catch (e: Exception) {
        if (!isUniqueViolation(e)) throw e
        serverTransaction {
            if (!PostVisibility.canViewInTransaction(postId, userId, lockPost = true)) return@serverTransaction false
            !PostLikes.selectAll()
                .where { (PostLikes.postId eq postId) and (PostLikes.userId eq userId) }
                .empty()
        }
    }
}

suspend fun PostInteractionService.hasLiked(postId: String, userId: String): Boolean = serverTransaction {
    !PostLikes.selectAll()
        .where { (PostLikes.postId eq postId) and (PostLikes.userId eq userId) }
        .empty()
}

suspend fun PostInteractionService.unlikePost(postId: String, userId: String): Boolean {
    return serverTransaction {
        val postExists = Posts.select(Posts.id).where { Posts.id eq postId }.limit(1).any()
        PostLikes.deleteWhere { (PostLikes.postId eq postId) and (PostLikes.userId eq userId) }
        postExists
    }
}
