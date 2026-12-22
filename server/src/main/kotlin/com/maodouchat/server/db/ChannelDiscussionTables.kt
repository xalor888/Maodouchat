package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

/** 频道与讨论群的一对一绑定关系（频道讨论群第一步：仅绑定，不含帖子镜像与评论 API）。 */
object ChannelDiscussionLinks : Table("channel_discussion_links") {
    val channelId = varchar("channel_id", 50)
    val groupId = varchar("group_id", 50)
    val boundBy = varchar("bound_by", 50)
    val boundAt = long("bound_at")
    override val primaryKey = PrimaryKey(channelId, name = "pk_channel_discussion_links")
}
