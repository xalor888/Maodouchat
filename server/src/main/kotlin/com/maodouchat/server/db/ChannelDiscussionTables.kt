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

/**
 * 频道帖子评论独立存储表（频道讨论群第二步）。
 *
 * 设计取舍：评论独立落表，不向绑定讨论群镜像/注入 E2EE 消息。
 * 原因：讨论群普通消息走客户端 E2EE SenderKey / Signal 信封链路，服务端无权也不应伪造群成员密文；
 * 独立存储可在保持零 E2EE 链路改造风险的前提下完成权限校验（须已绑定讨论群且调用者为群成员）、
 * 限流与游标分页。后续若需讨论群内实时线程视图，可通过客户端拉取或独立同步事件扩展。
 */
object ChannelPostComments : Table("channel_post_comments") {
    val id = varchar("id", 64)
    val channelId = varchar("channel_id", 50)
    val postId = varchar("post_id", 64)
    val authorId = varchar("author_id", 50)
    val content = text("content")
    val createdAt = long("created_at")
    val deletedAt = long("deleted_at").nullable()
    val editedAt = long("edited_at").nullable()
    override val primaryKey = PrimaryKey(id, name = "pk_channel_post_comments")

    init {
        index("idx_channel_post_comments_post_page", false, channelId, postId, createdAt, id)
        index("idx_channel_post_comments_author_time", false, authorId, createdAt)
    }
}
