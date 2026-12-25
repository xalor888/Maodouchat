package com.maodouchat.server.plugins

/**
 * Bot Inline Query 短生命周期内存注册表（单实例语义，无数据库迁移）。
 *
 * 注意：数据仅驻留在当前 JVM 进程内存中，服务重启即清空，多实例部署下不共享。
 * 生产化若需多实例一致，应替换为共享存储（如 Redis 或独立表 + TTL 清理作业）。
 */
internal object BotInlineQueryRegistry {
    const val MAX_ENTRIES = 4096
    const val TTL_MS = 120_000L
    const val MAX_QUERY_CHARS = 256
    const val MAX_RESULTS = 32
    const val MAX_RESULT_ID_CHARS = 64
    const val MAX_TITLE_CHARS = 200
    const val MAX_DESCRIPTION_CHARS = 500
    const val MAX_INPUT_MESSAGE_TEXT_CHARS = 4096
    /** `offset` / `nextOffset` 的长度上限（Telegram 同字段也是 64 字节级）。 */
    const val MAX_OFFSET_CHARS = 64

    enum class Status { PENDING, READY }

    data class ResultItem(
        val id: String,
        val title: String,
        val description: String? = null,
        val inputMessageText: String,
    )

    data class Entry(
        val id: String,
        val botId: String,
        val chatId: String,
        val userId: String,
        val query: String,
        val createdAt: Long,
        val status: Status,
        val results: List<ResultItem>?,
        val cacheTime: Int = 0,
        /** bot 在 `answerInlineQuery` 里给的 `nextOffset`；null = 没有下一页。 */
        val nextOffset: String? = null,
    )

    sealed class AnswerOutcome {
        data class Ok(val count: Int) : AnswerOutcome()
        data object NotFound : AnswerOutcome()
        data object Forbidden : AnswerOutcome()
        data object AlreadyAnswered : AnswerOutcome()
        data class InvalidResults(val message: String) : AnswerOutcome()
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private var clock: () -> Long = System::currentTimeMillis

    fun record(
        id: String,
        botId: String,
        chatId: String,
        userId: String,
        query: String,
    ): Entry = synchronized(lock) {
        val now = clock()
        pruneExpiredLocked(now)
        if (!entries.containsKey(id)) {
            while (entries.size >= MAX_ENTRIES) {
                val eldestKey = entries.keys.firstOrNull() ?: break
                entries.remove(eldestKey)
            }
        }
        val entry = Entry(
            id = id,
            botId = botId,
            chatId = chatId,
            userId = userId,
            query = query,
            createdAt = now,
            status = Status.PENDING,
            results = null,
            cacheTime = 0,
        )
        entries[id] = entry
        entry
    }

    fun get(id: String): Entry? = synchronized(lock) {
        pruneExpiredLocked(clock())
        entries[id]
    }

    /**
     * 在同一把锁内按「存在性 → bot 归属 → PENDING 状态 → 结果合法性」顺序校验并落库。
     * 传 `results = null` 表示外层 JSON 结构非法（例如非数组或单条字段类型错误），
     * 仍会在确认存在/归属/状态后再返回 `InvalidResults("invalid results")`。
     */
    fun answer(
        id: String,
        botId: String,
        results: List<ResultItem>?,
        cacheTime: Int = 0,
        nextOffset: String? = null,
    ): AnswerOutcome = synchronized(lock) {
        pruneExpiredLocked(clock())
        val existing = entries[id] ?: return@synchronized AnswerOutcome.NotFound
        if (existing.botId != botId) return@synchronized AnswerOutcome.Forbidden
        if (existing.status != Status.PENDING) return@synchronized AnswerOutcome.AlreadyAnswered
        val validationError = if (results == null) "invalid results" else validateResults(results)
        if (validationError != null) return@synchronized AnswerOutcome.InvalidResults(validationError)
        val safeResults = results!!.toList()
        entries[id] = existing.copy(
            status = Status.READY,
            results = safeResults,
            cacheTime = cacheTime.coerceAtLeast(0),
            nextOffset = nextOffset?.takeIf { it.isNotBlank() }?.take(MAX_OFFSET_CHARS),
        )
        AnswerOutcome.Ok(safeResults.size)
    }

    fun validateResults(results: List<ResultItem>): String? {
        if (results.isEmpty() || results.size > MAX_RESULTS) return "invalid results"
        for (item in results) {
            if (item.id.isBlank() || item.id.length > MAX_RESULT_ID_CHARS) return "invalid results"
            if (item.title.isBlank() || item.title.length > MAX_TITLE_CHARS) return "invalid results"
            if (item.description != null && item.description.length > MAX_DESCRIPTION_CHARS) return "invalid results"
            if (item.inputMessageText.isBlank() || item.inputMessageText.length > MAX_INPUT_MESSAGE_TEXT_CHARS) {
                return "invalid results"
            }
        }
        return null
    }

    private fun pruneExpiredLocked(now: Long) {
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next().value
            if (now - entry.createdAt >= TTL_MS) {
                iter.remove()
            }
        }
    }

    internal fun setClockForTest(newClock: () -> Long) = synchronized(lock) {
        clock = newClock
    }

    internal fun resetClockForTest() = synchronized(lock) {
        clock = System::currentTimeMillis
    }

    internal fun clearForTest() = synchronized(lock) {
        entries.clear()
        clock = System::currentTimeMillis
    }

    internal fun sizeForTest(): Int = synchronized(lock) {
        pruneExpiredLocked(clock())
        entries.size
    }
}
