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

    override val primaryKey = PrimaryKey(inboxUri, activityId)

    init {
        uniqueIndex("uq_federation_delivery_inbox_activity", inboxUri, activityId)
        index("idx_federation_delivery_due", false, nextAttemptAt)
    }
}
