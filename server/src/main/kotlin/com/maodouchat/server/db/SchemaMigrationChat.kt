package com.maodouchat.server.db

import org.jetbrains.exposed.sql.transactions.TransactionManager

/** 群管理扩展：每群独立成员上限列（H2 + PostgreSQL 共用 ADD COLUMN IF NOT EXISTS）。 */
internal fun addChatMemberLimitColumn() {
    TransactionManager.current().exec(
        "ALTER TABLE IF EXISTS chats ADD COLUMN IF NOT EXISTS member_limit INTEGER NULL"
    )
}

/** 频道公开 @username 列与唯一索引（H2 + PostgreSQL 共用；NULL 多行不冲突）。 */
internal fun addChatChannelUsernameColumn() {
    val hasTable = TransactionManager.current().exec(
        "SELECT COUNT(*) FROM information_schema.tables " +
            "WHERE table_schema = CURRENT_SCHEMA " +
            "AND LOWER(table_name) = 'chats'",
    ) { rs ->
        rs.next()
        rs.getInt(1)
    } ?: 0
    if (hasTable == 0) return
    TransactionManager.current().exec(
        "ALTER TABLE IF EXISTS chats ADD COLUMN IF NOT EXISTS channel_username VARCHAR(50) NULL"
    )
    TransactionManager.current().exec(
        "CREATE UNIQUE INDEX IF NOT EXISTS uq_chats_channel_username ON chats (channel_username)"
    )
}

/** 规则文件夹云同步列：动态规则 JSON 与单调更新时间（H2 + PostgreSQL 共用）。 */
internal fun addChatFolderRuleColumns() {
    val hasTable = TransactionManager.current().exec(
        "SELECT COUNT(*) FROM information_schema.tables " +
            "WHERE table_schema = CURRENT_SCHEMA " +
            "AND LOWER(table_name) = 'chat_folders'",
    ) { rs ->
        rs.next()
        rs.getInt(1)
    } ?: 0
    if (hasTable == 0) return
    TransactionManager.current().exec(
        "ALTER TABLE IF EXISTS chat_folders ADD COLUMN IF NOT EXISTS rule_json TEXT NULL"
    )
    TransactionManager.current().exec(
        "ALTER TABLE IF EXISTS chat_folders ADD COLUMN IF NOT EXISTS rule_updated_at BIGINT NOT NULL DEFAULT 0"
    )
}
