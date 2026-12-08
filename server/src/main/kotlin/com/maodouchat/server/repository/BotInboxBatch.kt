package com.maodouchat.server.repository

// bot 收件箱批量写入：一次 fanout 只开一个事务（第 20 轮事件循环 JDBC 收敛）。
import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.BotUpdateInbox
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll

/**
 * 把同一事件对 N 个 bot 的收件箱写入合并成**一个**事务。
 *
 * 逐字保持 [enqueueUpdate] 的写语义：
 * - 超过 [MAX_UPDATE_JSON_CHARS] 的事件整条丢弃（不截断），其余照常写入；
 * - 每个 bot 先 `BotApps ... forUpdate()`，bot 禁用或 owner 不可投递则跳过；
 * - 写前执行 [evictOldestInboxLocked] 的 FIFO 规则，上限 [MAX_INBOX_PENDING_PER_BOT] 不变。
 *
 * 锁序：一批内按 botId 升序先取全部 `BotApps` 行锁，再按调用方顺序插入。
 * 两个群共享 bot 时不会因目标列表顺序不同而反向加锁；代价是整批持锁到提交，
 * 与逐 bot 事务相比单次锁窗口更长（压测数字见 round20 文档）。
 */
suspend fun BotRepository.enqueueUpdates(items: List<Pair<String, String>>) {
    if (items.isEmpty()) return
    serverTransaction {
        enqueueUpdatesInTransaction(items)
    }
}

/** 事务内批量入队；调用方已持有事务时复用，不再另开连接。 */
internal fun BotRepository.enqueueUpdatesInTransaction(
    items: List<Pair<String, String>>,
    now: Long = System.currentTimeMillis()
) {
    if (items.isEmpty()) return
    val accepted = items.filter { (botId, updateJson) -> isUpdateJsonWritable(botId, updateJson) }
    if (accepted.isEmpty()) return
    val botIds = accepted.map { it.first }.distinct().sorted()
    // 一条 SELECT ... FOR UPDATE 锁住这批 bot 行（按 id 升序，避免与删除/停用流程反向加锁）。
    val bots = BotApps.selectAll()
        .where { (BotApps.id inList botIds) and (BotApps.enabled eq true) }
        .orderBy(BotApps.id to org.jetbrains.exposed.sql.SortOrder.ASC)
        .forUpdate()
        .toList()
    if (bots.isEmpty()) return
    // owner 门禁与 isOwnerDeliverable 完全一致；一次查完所有 owner。
    val ownerIds = bots.map { it[BotApps.ownerUserId] }.distinct()
    val owners = Users.selectAll()
        .where { Users.id inList ownerIds }
        .associateBy { it[Users.id] }
    val deliverable = bots.filter { bot ->
        val owner = owners[bot[BotApps.ownerUserId]] ?: return@filter false
        owner[Users.deletedAt] == null &&
            owner[Users.suspendedUntil] <= now &&
            owner[Users.messageRestrictedUntil] <= now &&
            owner[Users.postRestrictedUntil] <= now
    }.map { it[BotApps.id] }.toSet()
    val writable = accepted.filter { it.first in deliverable }
    if (writable.isEmpty()) return

    // 同一 bot 多条时退回逐条淘汰，保持 evictOldestInboxLocked 的逐次语义。
    val perBot = writable.groupBy { it.first }
    if (perBot.values.any { it.size > 1 }) {
        writable.forEach { (botId, updateJson) ->
            evictOldestInboxLocked(botId)
            BotUpdateInbox.insert {
                it[BotUpdateInbox.botId] = botId
                it[BotUpdateInbox.updateJson] = updateJson
                it[createdAt] = now
            }
        }
        return
    }

    // FIFO 淘汰逐 bot 复用 evictOldestInboxLocked（语义逐字不变）。
    writable.forEach { (botId, _) -> evictOldestInboxLocked(botId) }
    BotUpdateInbox.batchInsert(writable, shouldReturnGeneratedValues = false) { (botId, updateJson) ->
        this[BotUpdateInbox.botId] = botId
        this[BotUpdateInbox.updateJson] = updateJson
        this[BotUpdateInbox.createdAt] = now
    }
}

/** 超过 [MAX_UPDATE_JSON_CHARS] 的 JSON 与单条入口一样整条丢弃并告警。 */
internal fun BotRepository.isUpdateJsonWritable(botId: String, updateJson: String): Boolean {
    if (updateJson.length > MAX_UPDATE_JSON_CHARS) {
        logger.warn(
            "Bot update json too large ({} chars), dropping for {}",
            updateJson.length,
            botId
        )
        return false
    }
    return true
}
