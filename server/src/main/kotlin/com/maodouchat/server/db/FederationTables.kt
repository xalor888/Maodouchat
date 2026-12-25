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

/**
 * **跨实例身份映射**：把"对端 actor"落到"本实例的频道"上。
 *
 * ## 为什么必须落库
 * 入站 `Follow` 校验通过后，当前实现只回一个 `Accept` 就结束——**谁关注了、inbox 是什么，全都没留痕**。
 * 于是运营方看不到"我的频道在别的实例上有多少订阅者"，`Undo` 也无从对应。
 * 这张表就是复核意见里「跨实例身份映射」的最小落地：`(频道, 对端 actor)` → 唯一的订阅关系。
 *
 * ## 语义边界（如实）
 * - 记的是**关系**，不是"对端用户在我们这里的账号"——本地没有它的用户行，也不该有；
 * - `actor_name` 只有在解析到对端 actor 文档时才填，允许为空（**不猜**）；
 * - `inbox_uri` 用于将来主动投递（如 `Undo` 回执），同样允许为空。
 */
object FederationFollowers : Table("federation_followers") {
    val id = varchar("id", 64)
    /** 本实例频道 actor 的 URI（如 `https://a.test/ap/channels/news`）——用它而不是 chatId：
     *  从入站请求里只拿得到 URI，反查 chatId 需要额外解析；URI 才是协议侧的真实身份。 */
    val channelActorUri = varchar("channel_actor_uri", 512)
    /** 对端 actor URI（如 `https://b.test/users/alice`）。 */
    val actorUri = varchar("actor_uri", 512)
    val actorName = varchar("actor_name", 200).nullable()
    val inboxUri = varchar("inbox_uri", 512).nullable()
    val createdAt = long("created_at")

    override val primaryKey = PrimaryKey(id)

    init {
        // 同一频道 + 同一 actor 只允许一行：重复 Follow 必须 upsert，而不是长出第二条订阅。
        uniqueIndex("uq_federation_followers_channel_actor", channelActorUri, actorUri)
        index("idx_federation_followers_channel_created", false, channelActorUri, createdAt)
    }
}

/**
 * **出站方向的跨实例订阅**：本实例的频道关注了哪些对端 actor。
 *
 * ## 为什么必须落库
 * `POST /api/channels/{chatId}/federation-follow` 会把 `Follow` 排进待发队列并返回 202，
 * 但对端回 `Accept` 之后，**我们这边什么都没有**——运营方无法回答"我关注了谁、对端到底接受了没有"。
 * `Accept` 入站解析出来后同样无处置可放（`grep outcome.accept` 为 0）。这张表补的就是这一段。
 *
 * ## 状态机（只有两态，刻意不设 FAILED）
 * - `PENDING`：`Follow` 已入队/已发出，**尚未**收到 `Accept`；
 * - `ACCEPTED`：收到 `Accept` 且验签通过。
 *
 * 不设 `FAILED` 的理由：投递失败由 `federation_delivery_queue` 自己的退避与放弃逻辑负责，
 * 这里记的是"关系"，不是"投递尝试"。把两者混在一张表里会让"重试中"与"关系已建立"无法区分。
 *
 * ## 与 `federation_followers` 的方向
 * - `federation_followers`：对端 → 我（别人关注我的频道）；
 * - `federation_following`：我 → 对端（我的频道关注别人）。
 * 两张表**不能合并**：同一对 `(channel, actor)` 两个方向可以同时存在，语义完全相反。
 */
object FederationFollowing : Table("federation_following") {
    val id = varchar("id", 64)
    /** 本实例频道 actor 的 URI（发起关注的一方）。 */
    val channelActorUri = varchar("channel_actor_uri", 512)
    /** 对端 actor URI（被关注的一方）。 */
    val actorUri = varchar("actor_uri", 512)
    /** `PENDING` / `ACCEPTED`。 */
    val status = varchar("status", 16)
    val createdAt = long("created_at")
    val acceptedAt = long("accepted_at").nullable()

    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex("uq_federation_following_channel_actor", channelActorUri, actorUri)
        index("idx_federation_following_channel_created", false, channelActorUri, createdAt)
    }
}
