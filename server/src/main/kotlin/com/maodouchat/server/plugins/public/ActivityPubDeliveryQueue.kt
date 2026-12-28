package com.maodouchat.server.plugins

/**
 * 出站联邦投递的**待发队列**（B1 第十片的抽象部分）。
 *
 * 只定义「排队 / 取到期项 / 记录结果」三件事，具体存储由实现决定：
 * - [InMemoryActivityPubDeliveryQueue]：单实例或测试用，**进程重启即丢失**；
 * - 生产实现应为数据库表 + 迁移（尚未完成，见 `docs/rescue-roadmap.md` B1）。
 *
 * ## 语义约定
 * - 同一个 `(inboxUri, activityId)` 重复入队视为**幂等**：已存在则更新载荷并重置计数，
 *   不产生两条待发项（避免同一活动被投递两次）；
 * - `due(now)` 返回所有 `nextAttemptAtMs <= now` 且未放弃的项，按到期时间升序；
 * - 失败重试的间隔与放弃条件**由 [ActivityPubDeliveryPolicy] 决定**，本类不重复实现策略。
 */
interface ActivityPubDeliveryQueue {

    /** 一条待投递活动。 */
    data class Pending(
        val inboxUri: String,
        val activityId: String,
        val payload: String,
        val attempts: Int,
        val nextAttemptAtMs: Long,
    )

    /** 入队（幂等）。 */
    suspend fun enqueue(inboxUri: String, activityId: String, payload: String, nowMs: Long): Pending

    /** 取到期项（按 `nextAttemptAtMs` 升序）。 */
    suspend fun due(nowMs: Long, limit: Int = DEFAULT_DUE_LIMIT): List<Pending>

    /**
     * 记录一次失败：按 [ActivityPubDeliveryPolicy] 计算下次时间或移除（放弃）。
     *
     * @return `true` 表示已安排重试；`false` 表示已放弃并从队列移除。
     */
    suspend fun recordFailure(inboxUri: String, activityId: String, nowMs: Long, jitter: Double = 0.0): Boolean

    /** 记录成功：从队列移除。 */
    suspend fun recordSuccess(inboxUri: String, activityId: String)

    /** 当前待发条数（诊断/测试用）。 */
    suspend fun size(): Int

    companion object {
        const val DEFAULT_DUE_LIMIT: Int = 50
    }
}

/**
 * 进程内实现：**仅用于单实例与测试**。
 *
 * 限制（刻意写明，防止被当作生产可用）：重启丢队列、多实例不共享、无持久化重试。
 * 生产必须换成表实现——那时本类仍可保留给测试。
 */
class InMemoryActivityPubDeliveryQueue : ActivityPubDeliveryQueue {
    private val lock = Any()
    private val items = object : LinkedHashMap<String, ActivityPubDeliveryQueue.Pending>(64, 0.75f, false) {}

    private fun key(inboxUri: String, activityId: String) = "$inboxUri|$activityId"

    override suspend fun enqueue(
        inboxUri: String,
        activityId: String,
        payload: String,
        nowMs: Long,
    ): ActivityPubDeliveryQueue.Pending = synchronized(lock) {
        val pending = ActivityPubDeliveryQueue.Pending(
            inboxUri = inboxUri,
            activityId = activityId,
            payload = payload,
            attempts = 0,
            nextAttemptAtMs = nowMs,
        )
        items[key(inboxUri, activityId)] = pending
        pending
    }

    override suspend fun due(nowMs: Long, limit: Int): List<ActivityPubDeliveryQueue.Pending> = synchronized(lock) {
        items.values
            .filter { it.nextAttemptAtMs <= nowMs }
            .sortedBy { it.nextAttemptAtMs }
            .take(limit.coerceAtLeast(0))
    }

    override suspend fun recordFailure(inboxUri: String, activityId: String, nowMs: Long, jitter: Double): Boolean = synchronized(lock) {
        val k = key(inboxUri, activityId)
        val current = items[k] ?: return@synchronized false
        when (val decision = ActivityPubDeliveryPolicy.nextDecision(current.attempts + 1, nowMs, jitter)) {
            is ActivityPubDeliveryPolicy.Decision.Retry -> {
                items[k] = current.copy(
                    attempts = decision.attemptNumber - 1,
                    nextAttemptAtMs = decision.nextAttemptAtMs,
                )
                true
            }
            is ActivityPubDeliveryPolicy.Decision.GiveUp -> {
                items.remove(k)
                false
            }
        }
    }

    override suspend fun recordSuccess(inboxUri: String, activityId: String) = synchronized(lock) {
        items.remove(key(inboxUri, activityId))
        Unit
    }

    override suspend fun size(): Int = synchronized(lock) { items.size }
}
