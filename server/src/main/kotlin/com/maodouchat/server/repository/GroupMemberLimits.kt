package com.maodouchat.server.repository

import com.maodouchat.server.db.Chats
import org.jetbrains.exposed.sql.ResultRow

/**
 * 群成员上限的唯一求值点：群记录有独立上限时覆盖全局 max_group_size，否则回退全局。
 * 调用方需已锁定 chats 行，保证读到的 member_limit 与后续写入处于同一事务。
 */
internal fun effectiveGroupMemberLimit(chat: ResultRow, globalMax: Int): Int =
    (chat[Chats.memberLimit] ?: globalMax).coerceAtLeast(0)
