package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

/**
 * 出站联邦投递队列（B1 第十四片）。
 *
 * 与 `InMemoryActivityPubDeliveryQueue` 一一对应，但**持久化**：进程重启不丢、多实例共享。
 *
 * ## 幂等
 * `(inbox_uri, activity_id)` 建**唯一索引**：同一活动对同一 inbox 只会有一行，重复入队应
 * `UPDATE` 而非插入第二行——这是 [com.maodouchat.server.plugins.ActivityPubDeliveryQueue.enqueue]
 * 承诺的"幂等"在数据库层的落地方式。
 *
 * ## 索引
 * `idx_federation_delivery_due(next_attempt_at)`：worker 每轮按到期时间取件，
 * 没有该索引时每次都要全表扫描。
 */
object FederationDeliveryQueue : Table("federation_delivery_queue") {
    val inboxUri = varchar("inbox_uri", 2048)
    val activityId = varchar("activity_id", 255)
    val payload = text("payload")
    val attempts = integer("attempts").default(0)
    val nextAttemptAt = long("next_attempt_at")
    val createdAt = long("created_at")

    /**
     * 幂等由**复合主键**保证，不再额外建唯一索引。
     *
     * 早期版本同时声明了 `PrimaryKey(inboxUri, activityId)` 与同名 `uniqueIndex(...)`：
     * 在 H2 上 `createMissingTablesAndColumns` 会尝试再建一次同名约束并报
     * `Constraint ... already exists`（全量测试实测），而主键本身已经提供唯一性——重复声明无收益。
     */
    override val primaryKey = PrimaryKey(inboxUri, activityId)

    init {
        index("idx_federation_delivery_due", false, nextAttemptAt)
    }
}

/**
 * 联邦入站请求的**重放票据**（B1 第二十五片）。
 *
 * 为什么需要落库：进程内 `ActivityPubReplayGuard` 的 TTL 表**各实例独立**——
 * 多节点部署时，同一个合法请求打到两个实例会各执行一次，重放防护等于减半。
 * 落库后由主键 `guard_key` 提供跨实例唯一性。
 *
 * 清理：`accept()` 在每次调用时顺带删除过期行，不依赖维护循环（避免忘记登记）。
 */
object FederationReplayKeys : Table("federation_replay_keys") {
    val guardKey = varchar("guard_key", 128)
    val seenAt = long("seen_at")

    override val primaryKey = PrimaryKey(guardKey)

    init {
        index("idx_federation_replay_seen", false, seenAt)
    }
}
