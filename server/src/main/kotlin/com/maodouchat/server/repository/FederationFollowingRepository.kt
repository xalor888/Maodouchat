package com.maodouchat.server.repository

import com.maodouchat.server.db.FederationFollowing
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.security.MessageDigest

/** 一条出站订阅（我的频道 → 对端 actor）。 */
data class FederationFollowingEntry(
    val id: String,
    val channelActorUri: String,
    val actorUri: String,
    val status: String,
    val createdAt: Long,
    val acceptedAt: Long?,
)

/** 每个频道最多记录多少条出站订阅。 */
internal const val MAX_FOLLOWING_PER_CHANNEL: Long = 10_000

/**
 * **出站方向**的联邦关系持久化（见 `db/FederationTables.kt` 的 `FederationFollowing`）。
 *
 * 三个动作对应出站订阅的生命周期：
 * - [recordPending]：`Follow` 入队成功后记一条 `PENDING`；
 * - [markAccepted]：收到对端 `Accept` 后置为 `ACCEPTED`；
 * - [list]：运营方查看"我的频道关注了谁、对端接受了没有"。
 */
class FederationFollowingRepository {

    companion object {
        const val STATUS_PENDING: String = "PENDING"
        const val STATUS_ACCEPTED: String = "ACCEPTED"
    }

    /**
     * 记录一次出站关注（幂等）。
     *
     * **已存在时不降级**：若这一对已经是 `ACCEPTED`，再发一次 `Follow`（用户重复点击）不能把它
     * 打回 `PENDING`——否则"对端已接受"这个事实会被一次重复请求抹掉。
     * `createdAt` 同理不刷新：它记的是关系的开始时间。
     */
    suspend fun recordPending(
        channelActorUri: String,
        actorUri: String,
        nowMs: Long = System.currentTimeMillis(),
        maxFollowing: Long = MAX_FOLLOWING_PER_CHANNEL,
    ): Boolean = serverTransaction {
        val id = stableId(channelActorUri, actorUri)
        val existing = FederationFollowing.selectAll()
            .where { FederationFollowing.id eq id }
            .limit(1)
            .any()
        if (existing) return@serverTransaction true
        val current = FederationFollowing.selectAll()
            .where { FederationFollowing.channelActorUri eq channelActorUri }
            .count()
        if (current >= maxFollowing) return@serverTransaction false
        FederationFollowing.insert {
            it[FederationFollowing.id] = id
            it[FederationFollowing.channelActorUri] = channelActorUri
            it[FederationFollowing.actorUri] = actorUri
            it[status] = STATUS_PENDING
            it[createdAt] = nowMs
            it[acceptedAt] = null
        }
        true
    }

    /**
     * 对端回了 `Accept`：把关系置为已接受。
     *
     * @return `true` 表示确实有这样一条待确认的关系（或已经是 `ACCEPTED`）；
     *   `false` 表示**没有对应记录**——可能是本实例重启前发出的关注、或对端重复回了 Accept。
     *   调用方据此决定是否留痕，而不是默认成功。
     */
    suspend fun markAccepted(
        channelActorUri: String,
        actorUri: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = serverTransaction {
        val id = stableId(channelActorUri, actorUri)
        val row = FederationFollowing.selectAll()
            .where { FederationFollowing.id eq id }
            .limit(1)
            .firstOrNull() ?: return@serverTransaction false
        if (row[FederationFollowing.status] == STATUS_ACCEPTED) return@serverTransaction true
        FederationFollowing.update({ FederationFollowing.id eq id }) {
            it[status] = STATUS_ACCEPTED
            it[acceptedAt] = nowMs
        }
        true
    }

    suspend fun list(channelActorUri: String, limit: Int = 200): List<FederationFollowingEntry> =
        serverTransaction {
            FederationFollowing.selectAll()
                .where { FederationFollowing.channelActorUri eq channelActorUri }
                .orderBy(FederationFollowing.createdAt to SortOrder.DESC)
                .limit(limit.coerceIn(1, 500))
                .map {
                    FederationFollowingEntry(
                        id = it[FederationFollowing.id],
                        channelActorUri = it[FederationFollowing.channelActorUri],
                        actorUri = it[FederationFollowing.actorUri],
                        status = it[FederationFollowing.status],
                        createdAt = it[FederationFollowing.createdAt],
                        acceptedAt = it[FederationFollowing.acceptedAt],
                    )
                }
        }

    /** 与 `FederationFollowerRepository` 同一套派生规则，前缀不同（`fedg_` vs `fedf_`）以便日志区分方向。 */
    private fun stableId(channelActorUri: String, actorUri: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$channelActorUri\n$actorUri".toByteArray())
        return "fedg_" + digest.take(16).joinToString("") { "%02x".format(it) }
    }
}
