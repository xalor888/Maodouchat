package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

/**
 * 每用户每设备的统一同步游标（Phase 4 `user_pts`）。
 *
 * 语义：`(user_id, device_id)` 对应设备已成功消费并 ACK 的最大服务端事件序号 `pts`。
 * 推进必须单调（只增不减）。与 `messaging_v2_envelopes`（设备级密文信箱）并存：
 * 信箱负责投递 E2EE 密文载荷，本表负责跟踪用户级统一事件流消费水位。
 */
object UserSyncPoints : Table("user_sync_points") {
    val userId = varchar("user_id", 50)
    val deviceId = integer("device_id")
    val pts = long("pts").default(0L)
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(userId, deviceId, name = "pk_user_sync_points")
}

/**
 * 统一用户事件日志（Phase 4 `user_pts` 序号源）。
 *
 * 设计要点：
 * - `id` 全局自增，作为单调递增的 `pts` 来源；不存明文或密文，只存实体指针 `payload_ref`（如 messageId）。
 * - **O(1) 扇出策略**：
 *   - 私聊消息（`kind = "MESSAGE"`）：为每个去重参与者（通常为收发双方共 2 人）各写 1 行，`user_id` 为对应用户；
 *   - 群聊/频道消息（`kind = "GROUP_MESSAGE"`）：仅写 1 行，哨兵 `user_id = "*"`，读取端按调用方
 *     所在的 `chat_participants` 会话集合过滤，避免大群 O(N) 写放大。
 * - 因为需要支持哨兵 `user_id = "*"`，本表刻意不对 `users(id)` 建外键约束。
 */
object UserEvents : Table("user_events") {
    val id = long("id").autoIncrement()
    val userId = varchar("user_id", 50)
    val kind = varchar("kind", 32)
    val conversationId = varchar("conversation_id", 50).nullable()
    val payloadRef = varchar("payload_ref", 100).nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id, name = "pk_user_events")

    init {
        index("idx_user_events_user_id_id", false, userId, id)
        index("idx_user_events_user_conversation_id", false, userId, conversationId, id)
        index("idx_user_events_created_at", false, createdAt, id)
    }
}
