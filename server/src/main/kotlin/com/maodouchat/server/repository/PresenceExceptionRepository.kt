package com.maodouchat.server.repository

import com.maodouchat.server.db.PresenceExceptions
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.PresenceExceptionsResponse
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNull
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.selectAll

/** 在线状态可见性例外类型（TG 式 Always Share With / Never Share With）。 */
enum class PresenceExceptionKind {
    NONE,
    ALLOW,
    DENY;

    companion object {
        fun fromStored(value: String?): PresenceExceptionKind = when (value?.trim()?.uppercase()) {
            "ALLOW" -> ALLOW
            "DENY" -> DENY
            else -> NONE
        }
    }
}

sealed interface ReplacePresenceExceptionsResult {
    data class Updated(val response: PresenceExceptionsResponse) : ReplacePresenceExceptionsResult
    data class TooMany(val maxPerList: Int) : ReplacePresenceExceptionsResult
    data object OwnerNotFound : ReplacePresenceExceptionsResult
}

/**
 * TG 式在线状态例外名单仓储（owner -> target 的 ALLOW/DENY 规则）。
 *
 * 规则：
 * - 单侧去重且排除自己后上限 [MAX_PER_LIST] 条；
 * - 同一 userId 同时出现在 allow 和 deny 时 **DENY 优先**（移出 allow，保留在 deny）；
 * - 过滤不存在或已注销的目标用户；
 * - 全量替换在同一事务内先删后插，保证原子性。
 */
class PresenceExceptionRepository {

    suspend fun getExceptions(ownerId: String): PresenceExceptionsResponse = serverTransaction {
        val allow = mutableListOf<String>()
        val deny = mutableListOf<String>()
        val rows = PresenceExceptions.selectAll()
            .where { PresenceExceptions.ownerId eq ownerId }
            .toList()
        val targets = rows.map { it[PresenceExceptions.targetId] }.distinct()
        // 目标可能已注销（历史残留）：读路径过滤已注销/不存在的目标，不返回幽灵 id。
        val activeTargets = if (targets.isEmpty()) emptySet() else Users.select(Users.id)
            .where { (Users.id inList targets) and Users.deletedAt.isNull() }
            .mapTo(hashSetOf()) { it[Users.id] }
        rows.forEach { row ->
            if (row[PresenceExceptions.targetId] !in activeTargets) return@forEach
            when (PresenceExceptionKind.fromStored(row[PresenceExceptions.kind])) {
                PresenceExceptionKind.ALLOW -> allow += row[PresenceExceptions.targetId]
                PresenceExceptionKind.DENY -> deny += row[PresenceExceptions.targetId]
                PresenceExceptionKind.NONE -> Unit
            }
        }
        PresenceExceptionsResponse(
            ok = true,
            allow = allow.sorted(),
            deny = deny.sorted(),
        )
    }

    suspend fun replaceExceptions(
        ownerId: String,
        allow: List<String>,
        deny: List<String>,
    ): ReplacePresenceExceptionsResult {
        if (allow.size > MAX_RAW_LIST_SIZE || deny.size > MAX_RAW_LIST_SIZE) {
            return ReplacePresenceExceptionsResult.TooMany(MAX_PER_LIST)
        }
        val normalizedAllow = allow.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != ownerId }
            .distinct()
            .toList()
        val normalizedDeny = deny.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != ownerId }
            .distinct()
            .toList()
        if (normalizedAllow.size > MAX_PER_LIST || normalizedDeny.size > MAX_PER_LIST) {
            return ReplacePresenceExceptionsResult.TooMany(MAX_PER_LIST)
        }

        // 冲突消解：同一 userId 同时出现时 DENY 优先。
        val denySet = normalizedDeny.toSet()
        val effectiveAllow = normalizedAllow.filterNot { it in denySet }
        val candidateIds = (effectiveAllow + normalizedDeny).distinct()

        return serverTransaction {
            // 锁 owner 行串行化同一用户的并发全量替换（READ COMMITTED 下否则可能交错成并集或主键冲突）。
            val ownerExists = Users.select(Users.id)
                .where { (Users.id eq ownerId) and Users.deletedAt.isNull() }
                .forUpdate()
                .firstOrNull() != null
            if (!ownerExists) return@serverTransaction ReplacePresenceExceptionsResult.OwnerNotFound

            val existingIds = if (candidateIds.isEmpty()) {
                emptySet()
            } else {
                Users.select(Users.id)
                    .where { (Users.id inList candidateIds) and Users.deletedAt.isNull() }
                    .mapTo(hashSetOf()) { it[Users.id] }
            }

            val finalAllow = effectiveAllow.filter { it in existingIds }.sorted()
            val finalDeny = normalizedDeny.filter { it in existingIds }.sorted()
            val now = System.currentTimeMillis()

            PresenceExceptions.deleteWhere { PresenceExceptions.ownerId eq ownerId }
            val rows = buildList {
                finalAllow.forEach { targetId -> add(targetId to PresenceExceptionKind.ALLOW.name) }
                finalDeny.forEach { targetId -> add(targetId to PresenceExceptionKind.DENY.name) }
            }
            if (rows.isNotEmpty()) {
                PresenceExceptions.batchInsert(rows) { (targetId, kind) ->
                    this[PresenceExceptions.ownerId] = ownerId
                    this[PresenceExceptions.targetId] = targetId
                    this[PresenceExceptions.kind] = kind
                    this[PresenceExceptions.updatedAt] = now
                }
            }

            ReplacePresenceExceptionsResult.Updated(
                PresenceExceptionsResponse(
                    ok = true,
                    allow = finalAllow,
                    deny = finalDeny,
                )
            )
        }
    }

    companion object {
        const val MAX_PER_LIST = 200
        private const val MAX_RAW_LIST_SIZE = 1000
    }
}

/** 事务内批量加载 [ownerId] 的全部在线状态例外映射（targetId -> kind）。 */
internal fun loadPresenceExceptionsInTx(ownerId: String): Map<String, PresenceExceptionKind> {
    val result = HashMap<String, PresenceExceptionKind>()
    PresenceExceptions.selectAll()
        .where { PresenceExceptions.ownerId eq ownerId }
        .forEach { row ->
            val kind = PresenceExceptionKind.fromStored(row[PresenceExceptions.kind])
            if (kind != PresenceExceptionKind.NONE) {
                result[row[PresenceExceptions.targetId]] = kind
            }
        }
    return result
}

/** 事务内按主键单点查询 [ownerId] 对 [viewerId] 的在线状态例外。 */
internal fun presenceExceptionKindInTx(ownerId: String, viewerId: String): PresenceExceptionKind {
    return PresenceExceptions.select(PresenceExceptions.kind)
        .where { (PresenceExceptions.ownerId eq ownerId) and (PresenceExceptions.targetId eq viewerId) }
        .firstOrNull()
        ?.let { PresenceExceptionKind.fromStored(it[PresenceExceptions.kind]) }
        ?: PresenceExceptionKind.NONE
}

/** 事务内检查 [ownerId] 是否至少配置了一条 ALLOW 例外（用于 nobody+ALLOW 场景允许进入广播过滤）。 */
internal fun hasAnyAllowPresenceExceptionInTx(ownerId: String): Boolean {
    return PresenceExceptions.select(PresenceExceptions.targetId)
        .where { (PresenceExceptions.ownerId eq ownerId) and (PresenceExceptions.kind eq PresenceExceptionKind.ALLOW.name) }
        .limit(1)
        .firstOrNull() != null
}
