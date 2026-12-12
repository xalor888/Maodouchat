package com.maodouchat.server.repository

import com.maodouchat.server.db.BotUpdateInbox
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.statements.jdbc.JdbcConnectionImpl
import org.jetbrains.exposed.sql.transactions.TransactionManager
import com.maodouchat.server.db.isH2Db

// 单 bot 收件箱积压上限：超限按 FIFO 淘汰最旧，防止停轮询 bot 的消息洪泛廉价放大 DB 写入。
internal const val MAX_INBOX_PENDING_PER_BOT = 500L
// 收件箱事件 JSON 上限：超限拒写（截断会从多字节字符/JSON token 中间切断，产生损坏行）。
internal const val MAX_UPDATE_JSON_CHARS = 16_000

// 须在事务内调用。
internal fun BotRepository.evictOldestInboxLocked(botId: String) {
    val pending = BotUpdateInbox.selectAll().where { BotUpdateInbox.botId eq botId }.count()
    if (pending < MAX_INBOX_PENDING_PER_BOT) return
    val overflow = (pending - MAX_INBOX_PENDING_PER_BOT + 1L).coerceAtLeast(1L).toInt()
    val oldestIds = BotUpdateInbox.selectAll()
        .where { BotUpdateInbox.botId eq botId }
        .orderBy(BotUpdateInbox.id to SortOrder.ASC)
        .limit(overflow)
        .map { it[BotUpdateInbox.id] }
    if (oldestIds.isNotEmpty()) {
        BotUpdateInbox.deleteWhere { BotUpdateInbox.id inList oldestIds }
    }
}

/**
 * 一批 bot 的 FIFO 淘汰：一条 SQL 删掉每个**已积压到上限**的 bot 的最旧一行。
 *
 * 第 21 轮 p50 修复：`fold` 掉的不是 count，而是 64 次 count+order+DELETE 在
 * `bot_update_inbox` 上的逐行扫描；这里改成一次分组计数 + LATERAL 批量删除。
 * 每个 bot 删除的条数与单条入口完全一致：`pending - (500 - newRowsPerBot)`；
 * 未满 500 的 bot 不删（`count >= 500` 子句逐 bot 判定）。
 * 计数走 `(bot_id, id)` 索引的 `LATERAL` 单 bot 精确扫描，不用 `= ANY(array)`
 * 触发整表 Seq Scan；64 个热 bot × 500 行的扫描约 20ms（见 round21 §3）。
 */
internal fun BotRepository.evictOldestInboxLockedBatch(
    botIds: Collection<String>,
    newRowsPerBot: Int = 1,
) {
    val ids = botIds.distinct()
    if (ids.isEmpty()) return
    val keepPerBot = MAX_INBOX_PENDING_PER_BOT
    if (newRowsPerBot > keepPerBot) return
    // H2 2.x 不支持 `DELETE ... USING`；测试夹具退回逐 bot 的 count+DELETE。
    // 行为相同（仅超限时淘汰最旧行），只是性能路径不适用于 H2。
    if (isH2Db()) {
        ids.forEach { evictOldestInboxLocked(it) }
        return
    }
    val placeholders = ids.joinToString(",") { "?" }
    val keepAfterInsert = keepPerBot - newRowsPerBot
    val sql = """
        DELETE FROM bot_update_inbox d
        USING (
          SELECT x.id
          FROM (SELECT unnest(ARRAY[$placeholders]) AS bot_id) u
          CROSS JOIN LATERAL (
            SELECT count(*) AS cnt
            FROM bot_update_inbox c
            WHERE c.bot_id = u.bot_id
          ) counts
          CROSS JOIN LATERAL (
            SELECT i.id FROM bot_update_inbox i
            WHERE i.bot_id = u.bot_id
            ORDER BY i.id ASC
            LIMIT GREATEST(counts.cnt - $keepAfterInsert, 0)
          ) x
          WHERE counts.cnt >= $keepPerBot
        ) victims
        WHERE d.id = victims.id
    """.trimIndent()
    val connection = (TransactionManager.current().connection as JdbcConnectionImpl).connection
    val ps = connection.prepareStatement(sql)
    try {
        ids.forEachIndexed { index, id -> ps.setString(index + 1, id) }
        ps.executeUpdate()
    } finally {
        ps.close()
    }
}
