package com.maodouchat.server.service

import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.repository.PostBroadcastAudience
import com.maodouchat.server.repository.VisibilityPolicy
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll

internal suspend fun FeedQueryService.getPostBroadcastAudience(postId: String): PostBroadcastAudience? =
    serverTransaction {
        Posts.selectAll().where { Posts.id eq postId }.firstOrNull()?.let { row ->
            PostBroadcastAudience(row[Posts.authorId], row[Posts.visibility])
        }
    }

/**
 * P1-SRV-12：动态事件（POST_DELETED / POST_COMMENTS_CHANGED）的在线收件人。
 * PRIVATE 只发作者；CONTACTS 发作者 + 非拉黑联系人；PUBLIC 剔除与作者双向拉黑的在线用户。
 * 联系人集合与拉黑集合均一次性批量读取，避免逐在线用户回查（N+1）。
 */
internal suspend fun postEventRecipientIds(
    audience: PostBroadcastAudience,
    onlineUserIds: Collection<String>,
): Set<String> {
    val online = onlineUserIds.asSequence().filter { it.isNotBlank() }.distinct().toList()
    if (online.isEmpty()) return emptySet()
    return serverTransaction {
        when (VisibilityPolicy.normalize(audience.visibility)) {
            "PRIVATE" -> if (audience.authorId in online) setOf(audience.authorId) else emptySet()
            "PUBLIC" -> {
                val blockedIds = BlockService().blockedEitherWayIdsInTx(audience.authorId, online)
                online.filterTo(hashSetOf()) { it == audience.authorId || it !in blockedIds }
            }
            "CONTACTS" -> {
                val blockedIds = BlockService().blockedEitherWayIdsInTx(audience.authorId, online)
                val contactIds = SocialGraphService.contactIds(audience.authorId)
                online.filterTo(hashSetOf()) { it == audience.authorId || (it in contactIds && it !in blockedIds) }
            }
            else -> emptySet()
        }
    }
}
