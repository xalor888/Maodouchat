package com.maodouchat.server.repository

import com.maodouchat.server.db.FederationFollowers
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.selectAll
import java.security.MessageDigest

/** 一条跨实例订阅关系（频道 actor ← 对端 actor）。 */
data class FederationFollower(
    val id: String,
    val channelActorUri: String,
    val actorUri: String,
    val actorName: String?,
    val inboxUri: String?,
    val createdAt: Long,
)

/**
 * 跨实例身份映射的持久化（见 `db/FederationTables.kt` 的 `FederationFollowers`）。
 *
 * 三个动作对应联邦生命周期的三段：
 * - [record]：入站 `Follow` 通过验签后**记下这段关系**（此前只回 Accept 就忘掉了）；
 * - [list]：运营方查看"我的频道被哪些实例的谁订阅了"；
 * - [remove]：对端 `Undo` 或运营方主动清理时删掉。
 */
/** 每个频道最多记录多少个远端订阅者。超限只拒新增，不影响已有行的维护。 */
internal const val MAX_FOLLOWERS_PER_CHANNEL: Long = 10_000

class FederationFollowerRepository {

    /**
     * 幂等记录：同一 `(channelActorUri, actorUri)` 只会有一行。
     *
     * 用 `id` 的稳定派生值（URI 的 SHA-256 前 32 hex）而不是随机 UUID：
     * 这样"重复 Follow 走 upsert"不依赖先查后插的竞态窗口——主键本身就是确定性的。
     */
    suspend fun record(
        channelActorUri: String,
        actorUri: String,
        actorName: String? = null,
        inboxUri: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        /** 该频道允许的最大订阅行数；测试用小值即可验证"超限拒新增"。 */
        maxFollowers: Long = MAX_FOLLOWERS_PER_CHANNEL,
    ): Boolean = serverTransaction {
        val id = stableId(channelActorUri, actorUri)
        val existing = FederationFollowers.selectAll()
            .where { FederationFollowers.id eq id }
            .limit(1)
            .any()
        if (!existing) {
            // **每个频道的订阅行数必须有上限**：入站 `Follow` 只要签名合法就会走到这里，
            // 而对端可以签任意多个不同的 actor URI——没有上限时，一个恶意实例就能把表撑爆
            // （行数无界 = 磁盘与查询一起退化，而这条路径在公网可达）。
            // 到达上限后**不新增**，但仍允许已有 actor 的字段补全（走下面的 update 分支）。
            val current = FederationFollowers.selectAll()
                .where { FederationFollowers.channelActorUri eq channelActorUri }
                .count()
            if (current >= maxFollowers) return@serverTransaction false
        }
        if (existing) {
            // 已存在：只补全可能为空的字段（对端后来才解析出名字/inbox 的情况），
            // **不改 createdAt**——订阅的"开始时间"不该被重复投递刷新。
            FederationFollowers.update({ FederationFollowers.id eq id }) { stmt ->
                if (actorName != null) stmt[FederationFollowers.actorName] = actorName
                if (inboxUri != null) stmt[FederationFollowers.inboxUri] = inboxUri
            }
            true
        } else {
            FederationFollowers.insert {
                it[FederationFollowers.id] = id
                it[FederationFollowers.channelActorUri] = channelActorUri
                it[FederationFollowers.actorUri] = actorUri
                it[FederationFollowers.actorName] = actorName
                it[FederationFollowers.inboxUri] = inboxUri
                it[createdAt] = nowMs
            }
            true
        }
    }

    /**
     * 该频道的**真实订阅条数**。
     *
     * 为什么必须单独有它：`list()` 有显示上限（默认 200），而每频道允许记录到
     * `MAX_FOLLOWERS_PER_CHANNEL`。若 `OrderedCollection.totalItems` 取 `list().size`，
     * 订阅者超过上限时会**少报**——那正是本会话一直在抓的"安静地说假话"。
     */
    suspend fun count(channelActorUri: String): Long = serverTransaction {
        FederationFollowers.selectAll()
            .where { FederationFollowers.channelActorUri eq channelActorUri }
            .count()
    }

    /**
     * 分页读取：`offset/limit` 而不是只给 `limit`。
     *
     * 此前只有 `list(limit)`，调用方**没法取第二页**——而 `followers` 集合要对外报真实
     * `totalItems`（可到 10000），只给第一页就是"说得出总数、拿不到剩下的"。
     */
    suspend fun listPage(
        channelActorUri: String,
        offset: Int,
        limit: Int = 200,
    ): List<FederationFollower> = serverTransaction {
        FederationFollowers.selectAll()
            .where { FederationFollowers.channelActorUri eq channelActorUri }
            .orderBy(FederationFollowers.createdAt to SortOrder.DESC)
            .limit(limit.coerceIn(1, 500), offset = offset.coerceAtLeast(0).toLong())
            .map {
                FederationFollower(
                    id = it[FederationFollowers.id],
                    channelActorUri = it[FederationFollowers.channelActorUri],
                    actorUri = it[FederationFollowers.actorUri],
                    actorName = it[FederationFollowers.actorName],
                    inboxUri = it[FederationFollowers.inboxUri],
                    createdAt = it[FederationFollowers.createdAt],
                )
            }
    }

    suspend fun list(channelActorUri: String, limit: Int = 200): List<FederationFollower> = serverTransaction {
        FederationFollowers.selectAll()
            .where { FederationFollowers.channelActorUri eq channelActorUri }
            .orderBy(FederationFollowers.createdAt to SortOrder.DESC)
            .limit(limit.coerceIn(1, 500))
            .map {
                FederationFollower(
                    id = it[FederationFollowers.id],
                    channelActorUri = it[FederationFollowers.channelActorUri],
                    actorUri = it[FederationFollowers.actorUri],
                    actorName = it[FederationFollowers.actorName],
                    inboxUri = it[FederationFollowers.inboxUri],
                    createdAt = it[FederationFollowers.createdAt],
                )
            }
    }

    /** 对端 `Undo Follow`：只删这一条关系，返回是否真的删掉了。 */
    suspend fun remove(channelActorUri: String, actorUri: String): Boolean = serverTransaction {
        val removed = FederationFollowers.deleteWhere {
            (FederationFollowers.channelActorUri eq channelActorUri) and
                (FederationFollowers.actorUri eq actorUri)
        }
        removed > 0
    }

    private fun stableId(channelActorUri: String, actorUri: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$channelActorUri\n$actorUri".toByteArray())
        return "fedf_" + digest.take(16).joinToString("") { "%02x".format(it) }
    }
}
