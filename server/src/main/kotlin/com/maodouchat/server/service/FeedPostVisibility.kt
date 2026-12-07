package com.maodouchat.server.service

// 动态帖子可见性簇：可见性与作者判定（原 FeedPostQueries 扩展按域拆出，零行为改动）。

import com.maodouchat.server.db.Posts
import com.maodouchat.server.repository.PostVisibility
import kotlinx.coroutines.Dispatchers
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction

suspend fun FeedQueryService.canView(postId: String, userId: String): Boolean =
    newSuspendedTransaction(Dispatchers.IO) {
        PostVisibility.canViewInTransaction(postId, userId, lockPost = false)
    }

suspend fun FeedQueryService.isAuthor(postId: String, userId: String): Boolean =
    newSuspendedTransaction(Dispatchers.IO) {
        Posts.selectAll().where { Posts.id eq postId }
            .firstOrNull()
            ?.get(Posts.authorId) == userId
    }

suspend fun FeedQueryService.getPostAuthorId(postId: String): String? =
    newSuspendedTransaction(Dispatchers.IO) {
        Posts.selectAll().where { Posts.id eq postId }.firstOrNull()?.get(Posts.authorId)
    }

suspend fun FeedQueryService.exists(postId: String): Boolean =
    newSuspendedTransaction(Dispatchers.IO) {
        !Posts.selectAll().where { Posts.id eq postId }.empty()
    }
