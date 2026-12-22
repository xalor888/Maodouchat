package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

// 会话与成员表。

object Chats : Table("chats") {
    val id = varchar("id", 50)
    val isGroup = bool("is_group").default(false)
    /** 会话类型：DIRECT / GROUP / CHANNEL / SECRET（密聊独立 1:1）。 */
    val chatType = varchar("chat_type", 20).default("DIRECT")
    val groupName = varchar("group_name", 200).nullable()
    val groupAnnouncement = text("group_announcement").nullable()
    val groupAvatar = varchar("group_avatar", 500).nullable()
    /** 频道公开 @username（仅 CHANNEL 使用；NULL 多行不冲突）。 */
    val channelUsername = varchar("channel_username", 50).nullable().uniqueIndex()
    val groupInviteToken = varchar("group_invite_token", 80).nullable().uniqueIndex()
    val groupInviteExpiresAt = long("group_invite_expires_at").default(0)
    val groupInviteMaxUses = integer("group_invite_max_uses").default(0)
    val groupInviteUseCount = integer("group_invite_use_count").default(0)
    /** 每群独立成员上限；NULL = 使用全局 max_group_size。 */
    val memberLimit = integer("member_limit").nullable()
    val memberRevision = long("member_revision").default(0)
    /** 1:1 阅后即焚时长（秒）；0=关；群聊强制 0 */
    val disappearingMessageSeconds = integer("disappearing_message_seconds").default(0)
    /** 会话最近一条消息预览（服务端缓存，用于列表展示） */
    val lastMessage = varchar("last_message", 200).nullable()
    val lastMessageType = varchar("last_message_type", 20).default("TEXT")
    val lastMessageTime = long("last_message_time").default(0L)
    override val primaryKey = PrimaryKey(id)
}

object ChatParticipants : Table("chat_participants") {
    val chatId = varchar("chat_id", 50) references Chats.id
    val userId = varchar("user_id", 50) references Users.id
    /** 角色：OWNER / ADMIN / MEMBER */
    val role = varchar("role", 20).default("MEMBER")
    /** 群头衔（由群主/管理员设置的自定义标签） */
    val title = varchar("title", 50).nullable()
    /** 我在本群的昵称 */
    val groupNickname = varchar("group_nickname", 100).nullable()
    /**
     * 加入时间（毫秒）。
     *
     * **刻意不设默认值**：`.default(System.currentTimeMillis())` 只在表对象初始化时求值一次，
     * 于是同进程内所有未显式赋值的插入都会拿到「进程启动时刻」这个陈旧时间戳；
     * 而 Phase 4 群哨兵事件的可见性过滤依赖 `events.created_at >= chat_participants.joined_at`，
     * 陈旧值会让后入群成员看到入群前的群事件（越权可见）。
     * 去掉默认值后，任何遗漏 `joinedAt` 的插入都会立刻以 NOT NULL 约束失败（显式暴露 bug，
     * 而不是静默写入一个陈旧时间戳）；生产代码的 7 处插入点与测试里的插入点均已显式赋值。
     * 存量历史行保持原值不变（它们由显式写入的路径产生）。
     */
    val joinedAt = long("joined_at")
    /** 禁言截止时间；0 表示未禁言 */
    val mutedUntil = long("muted_until").default(0)
    override val primaryKey = PrimaryKey(chatId, userId)

    // Bug #26: getChatsForUser / shareChat / getChatBetweenUsers 按 userId 查询
    // 主键 (chatId, userId) 无法用于仅 userId 的查询，需要单独索引
    init {
        index("idx_chat_participants_user_id", false, userId)
    }
}

/** Per-user conversation state. It never contains message plaintext. */

object ChatUserSettings : Table("chat_user_settings") {
    val chatId = varchar("chat_id", 50) references Chats.id
    val userId = varchar("user_id", 50) references Users.id
    val pinnedAt = long("pinned_at").default(0)
    val notificationsMuted = bool("notifications_muted").default(false)
    val archived = bool("archived").default(false)
    val markedUnread = bool("marked_unread").default(false)
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(chatId, userId)

    init { index("idx_chat_user_settings_user_archive", false, userId, archived) }
}

/**
 * 1:1 私聊唯一对：跨进程/多实例创建时用 DB 唯一约束防重复，
 * 进程内 synchronized 无法覆盖多 JVM。
 * pairKey = sorted(userA,userB).join(":")
 */

object DirectChatPairs : Table("direct_chat_pairs") {
    val pairKey = varchar("pair_key", 120)
    val chatId = varchar("chat_id", 50) references Chats.id
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(pairKey)

    init {
        index("idx_direct_chat_pairs_chat", false, chatId)
    }
}

/**
 * 密聊唯一对：与 [DirectChatPairs] 分开，同一对人可同时有普通私聊和密聊。
 * pairKey = sorted(userA,userB).join(":")
 */

object SecretChatPairs : Table("secret_chat_pairs") {
    val pairKey = varchar("pair_key", 120)
    val chatId = varchar("chat_id", 50) references Chats.id
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(pairKey)

    init {
        index("idx_secret_chat_pairs_chat", false, chatId)
    }
}

