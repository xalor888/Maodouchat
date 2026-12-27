package com.maodouchat.server.service

import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.Users
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.AdminRankingResponse
import com.maodouchat.server.model.AdminStorageResponse
import com.maodouchat.server.model.OnlineUserAdminResponse
import com.maodouchat.server.model.RankingEntryResponse
import com.maodouchat.server.model.StorageBreakdownEntry
import org.jetbrains.exposed.sql.JoinType
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNotNull
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNull
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.count
import org.jetbrains.exposed.sql.innerJoin
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.sum
import com.maodouchat.server.db.serverTransaction

suspend fun OperationsQueryService.ranking(topN: Int): AdminRankingResponse = serverTransaction {
    val msgCount = MessagingV2Messages.senderUserId.count()
    val topMessagers = MessagingV2Messages.join(
        Users,
        JoinType.INNER,
        MessagingV2Messages.senderUserId,
        Users.id,
    )
        .slice(MessagingV2Messages.senderUserId, Users.name, Users.avatar, msgCount)
        .selectAll()
        .where {
            Users.deletedAt.isNull() and
                (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE)
        }
        .groupBy(MessagingV2Messages.senderUserId, Users.name, Users.avatar)
        .orderBy(msgCount to SortOrder.DESC)
        .limit(topN)
        .map {
            RankingEntryResponse(
                userId = it[MessagingV2Messages.senderUserId],
                userName = it[Users.name],
                avatar = it[Users.avatar],
                value = it[msgCount]
            )
        }
    val postCount = Posts.authorId.count()
    val topPosters = (Posts innerJoin Users)
        .slice(Posts.authorId, Users.name, Users.avatar, postCount)
        .selectAll()
        .where { Users.deletedAt.isNull() and (Posts.status eq "PUBLISHED") }
        .groupBy(Posts.authorId, Users.name, Users.avatar)
        .orderBy(postCount to SortOrder.DESC)
        .limit(topN)
        .map {
            RankingEntryResponse(
                userId = it[Posts.authorId],
                userName = it[Users.name],
                avatar = it[Users.avatar],
                value = it[postCount]
            )
        }
    val storageSum = EncryptedAttachments.cipherSize.sum()
    val topStorageUsers = (EncryptedAttachments innerJoin Users)
        .slice(EncryptedAttachments.uploaderId, Users.name, Users.avatar, storageSum)
        .selectAll()
        .where { Users.deletedAt.isNull() and (EncryptedAttachments.status eq "COMMITTED") }
        .groupBy(EncryptedAttachments.uploaderId, Users.name, Users.avatar)
        .orderBy(storageSum to SortOrder.DESC)
        .limit(topN)
        .map {
            RankingEntryResponse(
                userId = it[EncryptedAttachments.uploaderId],
                userName = it[Users.name],
                avatar = it[Users.avatar],
                value = it[storageSum] ?: 0L,
                detail = "bytes"
            )
        }
    val grpMsgCount = MessagingV2Messages.conversationId.count()
    val mostActiveGroups = (MessagingV2Messages innerJoin Chats)
        .slice(MessagingV2Messages.conversationId, Chats.groupName, grpMsgCount)
        .selectAll()
        .where {
            (Chats.isGroup eq true) and
                (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE)
        }
        .groupBy(MessagingV2Messages.conversationId, Chats.groupName)
        .orderBy(grpMsgCount to SortOrder.DESC)
        .limit(topN)
        .map {
            RankingEntryResponse(
                userId = it[MessagingV2Messages.conversationId],
                userName = it[Chats.groupName] ?: it[MessagingV2Messages.conversationId],
                avatar = null,
                value = it[grpMsgCount]
            )
        }
    AdminRankingResponse(topMessagers, topPosters, topStorageUsers, mostActiveGroups)
}
suspend fun OperationsQueryService.storage(quotaBytes: Long): AdminStorageResponse = serverTransaction {
    // SQL 聚合：禁止把 encrypted_attachments 整表读进内存（行数可被上传路径放大）。
    val committed = EncryptedAttachments.status eq "COMMITTED"
    fun aggregate(name: String, category: Op<Boolean>): StorageBreakdownEntry {
        val sumExpr = EncryptedAttachments.cipherSize.sum()
        val countExpr = EncryptedAttachments.id.count()
        val row = EncryptedAttachments
            .slice(sumExpr, countExpr)
            .selectAll()
            .where { committed and category }
            .single()
        return StorageBreakdownEntry(
            category = name,
            fileCount = row[countExpr],
            totalBytes = row[sumExpr] ?: 0L,
        )
    }
    val encrypted = aggregate("encrypted", EncryptedAttachments.messageId.isNotNull())
    val orphan = aggregate("orphan", EncryptedAttachments.messageId.isNull())
    val byCategory = listOf(encrypted, orphan)
        .filter { it.fileCount > 0L }
        .sortedByDescending { it.totalBytes }
    val totalBytes = byCategory.sumOf { it.totalBytes }
    val totalFiles = byCategory.sumOf { it.fileCount }
    // per-user 只聚合到「每用户一行」，行数上限是用户数，而不是附件行数。
    val perUserSum = EncryptedAttachments.cipherSize.sum()
    val perUserBytes = EncryptedAttachments
        .slice(EncryptedAttachments.uploaderId, perUserSum)
        .selectAll()
        .where { committed }
        .groupBy(EncryptedAttachments.uploaderId)
        .map { it[perUserSum] ?: 0L }
    val usersNearQuota = perUserBytes.count { it >= quotaBytes * 0.8 }
    AdminStorageResponse(
        totalBytes = totalBytes,
        totalFiles = totalFiles,
        byCategory = byCategory,
        quotaPerUserBytes = quotaBytes,
        usersNearQuota = usersNearQuota.toLong()
    )
}
suspend fun OperationsQueryService.onlineUsers(limit: Int): List<OnlineUserAdminResponse> = serverTransaction {
    Users.selectAll().where {
        Users.deletedAt.isNull() and (Users.isOnline eq true)
    }.orderBy(Users.lastSeen to SortOrder.DESC).limit(limit).map {
        OnlineUserAdminResponse(
            id = it[Users.id],
            name = it[Users.name],
            email = it[Users.email],
            avatar = it[Users.avatar],
            lastSeen = it[Users.lastSeen],
            isModerator = it[Users.isModerator]
        )
    }
}
