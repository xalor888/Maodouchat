package com.maodouchat.server.db

import org.jetbrains.exposed.sql.transactions.TransactionManager



internal fun migrateAuthSessionState() {
    val now = System.currentTimeMillis()
    // Pre-session refresh tokens cannot satisfy the mandatory auth_session_id contract.
    TransactionManager.current().exec(
        "UPDATE refresh_tokens SET revoked_at = $now " +
            "WHERE revoked_at IS NULL AND (session_id IS NULL OR session_id = '')"
    )
    TransactionManager.current().exec(
        "UPDATE refresh_tokens SET revoked_at = $now WHERE revoked_at IS NULL AND NOT EXISTS (" +
            "SELECT 1 FROM auth_sessions s WHERE s.id = refresh_tokens.session_id " +
            "AND s.user_id = refresh_tokens.user_id AND s.revoked_at IS NULL)"
    )
    TransactionManager.current().exec(
        "DELETE FROM push_tokens WHERE auth_session_id IS NULL OR auth_session_id = '' OR NOT EXISTS (" +
            "SELECT 1 FROM auth_sessions s WHERE s.id = push_tokens.auth_session_id " +
            "AND s.user_id = push_tokens.user_id AND s.revoked_at IS NULL)"
    )
}



internal fun widenClientPrefsWritingStyleColumn() {
    // 按「实际连接的数据库」判断（而非 ServerConfig.databaseDriver——测试直接 connect 时该值可能仍是默认 H2）
    val isPostgres = org.jetbrains.exposed.sql.transactions.TransactionManager.current()
        .db.vendor.contains("postgres", ignoreCase = true)
    val sql = if (isPostgres) {
        "ALTER TABLE client_prefs ALTER COLUMN writing_style_custom TYPE VARCHAR(320)"
    } else {
        "ALTER TABLE client_prefs ALTER COLUMN writing_style_custom VARCHAR(320)"
    }
    TransactionManager.current().exec(sql)
}



internal fun widenFriendRequestMessageColumn() {
    val isPostgres = org.jetbrains.exposed.sql.transactions.TransactionManager.current()
        .db.vendor.contains("postgres", ignoreCase = true)
    val sql = if (isPostgres) {
        "ALTER TABLE friend_requests ALTER COLUMN message TYPE VARCHAR(300)"
    } else {
        "ALTER TABLE friend_requests ALTER COLUMN message VARCHAR(300)"
    }
    TransactionManager.current().exec(sql)
}



/**
 * W26：给既有 `auth_sessions` 表补 `identity_mismatch_count` 列（连续身份不一致计数）。
 *
 * 为什么必须走版本化迁移，而不是指望建表路径自动补列：
 * - 生产启动只跑 `runDatabaseMigrations()`（`Application.kt`），**不再**单独调建表；
 * - `SchemaUtils.createMissingTablesAndColumns` 只在 migration **v1** 里被调用，而
 *   `MigrationRunner` 对**已应用**的版本不会再跑——所以「既有库 + 新增列」必须显式 ALTER；
 * - 线上库是带卷的 PostgreSQL（`docker-compose.yml` 的 `postgres_data`），不会重建。
 *
 * 漏掉这一列的后果：`SignalKeyPackageUploading` 每次**成功**上传都会写
 * `identity_mismatch_count`，既有库上会直接撞「column not found」→ 密钥包上传全挂。
 *
 * 口径与既有加列迁移（migration v4）一致：`ALTER TABLE ... ADD COLUMN IF NOT EXISTS`，
 * H2 与 PostgreSQL 都支持，且可重复执行。
 */
internal fun addAuthSessionIdentityMismatchCountColumn() {
    TransactionManager.current().exec(
        "ALTER TABLE auth_sessions ADD COLUMN IF NOT EXISTS identity_mismatch_count INTEGER DEFAULT 0 NOT NULL"
    )
}
