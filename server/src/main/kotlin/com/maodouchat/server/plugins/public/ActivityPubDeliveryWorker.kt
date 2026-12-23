package com.maodouchat.server.plugins

/**
 * 出站投递的**单轮 worker**（B1 第十一片）。
 *
 * 逻辑纯粹、可单测：从 [queue] 取到期项 → 用注入的 [sender] 投递 → 成功移除 / 失败回填退避。
 * 实际调度（定时触发、并发度、崩溃恢复）由调用方决定；本类只回答"这一轮该做什么"。
 *
 * ## 为什么把 sender 注入
 * 真实投递需要签名（用本实例 actor 私钥给请求签 `Signature`）、HTTP、超时与重试语义。
 * 把传输层隔在外面，本类才能在没有网络的环境里被完整测试。
 *
 * ## 失败即重排
 * [sender] 抛异常与返回 `false` 等价——**都算一次失败**；这一点必须一致，否则"抛异常的那条"
 * 会在队列里永远停留（每次到期都重试、计数不增、上限永不触发）。
 */
class ActivityPubDeliveryWorker(
    private val queue: ActivityPubDeliveryQueue,
    private val sender: suspend (ActivityPubDeliveryQueue.Pending) -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val jitter: () -> Double = { (Math.random() - 0.5) * 0.2 },
) {
    /** 一轮统计，便于日志与指标。 */
    data class Result(val attempted: Int, val delivered: Int, val retried: Int, val givenUp: Int)

    /**
     * 执行一轮：最多处理 [limit] 条到期项。
     */
    suspend fun runOnce(limit: Int = ActivityPubDeliveryQueue.DEFAULT_DUE_LIMIT): Result {
        val now = clock()
        val batch = queue.due(now, limit)
        var delivered = 0
        var retried = 0
        var givenUp = 0
        for (pending in batch) {
            val ok = runCatching { sender(pending) }.getOrDefault(false)
            if (ok) {
                queue.recordSuccess(pending.inboxUri, pending.activityId)
                delivered++
            } else if (queue.recordFailure(pending.inboxUri, pending.activityId, now, jitter())) {
                retried++
            } else {
                givenUp++
            }
        }
        return Result(attempted = batch.size, delivered = delivered, retried = retried, givenUp = givenUp)
    }
}
