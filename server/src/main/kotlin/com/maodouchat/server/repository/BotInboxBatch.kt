package com.maodouchat.server.repository

// bot 收件箱批量写入：小批分组写入（第 21 轮把 64-bot 长事务的锁窗口缩到 16-bot）。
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
 * 把同一事件对 N 个 bot 的收件箱写入按 `FANOUT_INBOX_CHUNK_SIZE` 分组，每组一个事务。
 *
 * 第 20 轮把 64 个 bot 放进**一个**事务，`BotApps ... FOR UPDATE` 持锁到提交，
 * 同一群的 64 并发全在 `bot_apps` 行锁上排队（round20 p50 1009ms）。
 * 第 21 轮改为分组：每组只锁 16 个 bot，锁一释放下一组的请求就能拿到
 * 不同 bot 集合；总事务数 1→4（≤16 bot 的 fanout 仍是 1），500 FIFO 语义不变。
 *
 * 逐字保持 [enqueueUpdate] 的写语义：
 * - 超过 [MAX_UPDATE_JSON_CHARS] 的事件整条丢弃（不截断），其余照常写入；
 * - 每个 bot 先 `BotApps ... forUpdate()`，bot 禁用或 owner 不可投递则跳过；
 * - 写前执行 [evictOldestInboxLocked] 的 FIFO 规则，上限 [MAX_INBOX_PENDING_PER_BOT] 不变。
 *
 * 锁序：**每个分片内**按 botId 升序先取该片 `BotApps` 行锁，再按调用方顺序插入。
 * 两个群共享 bot 时不会因目标列表顺序不同而反向加锁；跨分片按升序串行推进。
 */
suspend fun BotRepository.enqueueUpdates(items: List<Pair<String, String>>) {
    if (items.isEmpty()) return
    items
        .sortedBy { it.first }
        .chunked(FANOUT_INBOX_CHUNK_SIZE)
        .forEach { chunk ->
            try {
                serverTransaction {
                    enqueueUpdatesInTransaction(chunk)
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                // 与逐 bot 入队的 try/catch 一致：一个分片失败不影响其它分片。
                logger.warn("Bot inbox chunk enqueue failed for {} bots", chunk.size, error)
            }
        }
}

/**
 * 按目标分组的延迟封装：≤16 个 bot 一次事务；64-bot 群为 4 个短事务。
 * 事件循环上它仍是 1 次 suspend 调度，JDBC 全部在 IO dispatcher。
 */
internal const val FANOUT_INBOX_CHUNK_SIZE = 16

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

    // 集合式 FIFO 淘汰：一条 SQL 删除每个已满 500 的 bot 的最旧行（第 21 轮 p50 修复）。
    evictOldestInboxLockedBatch(writable.map { it.first })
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
