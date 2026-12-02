package com.maodouchat.server.db

import org.jetbrains.exposed.sql.transactions.TransactionManager

/** 群管理扩展：每群独立成员上限列（H2 + PostgreSQL 共用 ADD COLUMN IF NOT EXISTS）。 */
internal fun addChatMemberLimitColumn() {
    TransactionManager.current().exec(
        "ALTER TABLE IF EXISTS chats ADD COLUMN IF NOT EXISTS member_limit INTEGER NULL"
    )
}
