package com.maodouchat.server.plugins

/**
 * 联邦子系统的**装配门面**（B1 第十七片）：把队列、签名投递、worker 与入站流水线收在一处，
 * 让 `Application` 只需构造一次、调用两个方法。
 *
 * 刻意保持薄：这里**没有业务规则**，只有组合与两个入口——
 * - [enqueueFollowAccept]：接受一次 Follow 后，把 `Accept` 排进待发队列；
 * - [pumpDeliveries]：跑一轮投递（由调用方的定时器驱动，服务端已有类似维护循环）。
 *
 * 这样 ServerConfig 的改动只是"new 一个对象 + 起一个循环"，不需要理解联邦内部。
 */
internal class ActivityPubFederationService(
    private val queue: ActivityPubDeliveryQueue,
    private val deliveryWorker: ActivityPubDeliveryWorker,
    private val inboxProcessor: ActivityPubInboxProcessor?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 入站处理器；为 null 时 inbox 路由保持 501（见 route 的 KDoc）。 */
    fun inbox(): ActivityPubInboxProcessor? = inboxProcessor

    /**
     * 把一次 `Accept` 排进队列。
     *
     * @param deliveryId 活动 id（用于幂等：同一 `(inbox, activityId)` 只会有一条待发）
     */
    fun enqueueFollowAccept(inboxUri: String, deliveryId: String, acceptJson: String): ActivityPubDeliveryQueue.Pending =
        queue.enqueue(inboxUri = inboxUri, activityId = deliveryId, payload = acceptJson, nowMs = clock())

    /** 跑一轮投递，返回本轮统计（供日志/指标）。 */
    suspend fun pumpDeliveries(limit: Int = ActivityPubDeliveryQueue.DEFAULT_DUE_LIMIT): ActivityPubDeliveryWorker.Result =
        deliveryWorker.runOnce(limit)

    /** 当前积压条数（监控用）。 */
    fun backlog(): Int = queue.size()
}
