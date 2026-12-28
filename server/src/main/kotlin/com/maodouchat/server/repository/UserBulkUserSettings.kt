package com.maodouchat.server.repository

// 用户批量设置簇：可发现性/隐私布尔开关批量写入（原 UserBulkModeration 扩展按域拆出，零行为改动）。

import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNull
import org.jetbrains.exposed.sql.update

/** 批量布尔开关统一命令，存在性检查 + 单事务写入，无逐 id 审计（路由统一 count 审计）。 */
suspend fun UserRepository.applyBulkUserSettings(
    actorId: String,
    ids: List<String>,
    field: UserSettingsField,
    value: Boolean,
): BulkDispositionResult {
    if (ids.isEmpty()) return BulkDispositionResult(emptyList(), emptyList())
    val updated = mutableListOf<String>()
    val skipped = mutableListOf<String>()
    serverTransaction {
        val existing = activeUserIdsInTx(ids)
        ids.forEach { id ->
            if (shouldSkipBulk(actorId, id, existing, skipSelf = true)) {
                skipped += id
                return@forEach
            }
            Users.update({ (Users.id eq id) and Users.deletedAt.isNull() }) {
                when (field) {
                    UserSettingsField.SEARCHABLE -> it[Users.searchable] = value
                    UserSettingsField.SHOW_STATUS -> it[Users.showStatus] = value
                    UserSettingsField.SHOW_ONLINE -> it[Users.showOnline] = value
                }
            }
            updated += id
        }
    }
    return BulkDispositionResult(updated, skipped)
}
