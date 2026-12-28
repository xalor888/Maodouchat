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
    /**
     * 解析远端 actor 的 `inbox` 地址（Accept 要投到对方的 inbox，而 Follow 里只有 actor URI）。
     * 为 `null` 时表示**不自动回 Accept**——宁可什么都不做，也不要投到猜出来的地址。
     */
    private val actorInboxResolver: (suspend (actorUri: String) -> String?)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 入站处理器；为 null 时 inbox 路由保持 501（见 route 的 KDoc）。 */
    fun inbox(): ActivityPubInboxProcessor? = inboxProcessor

    /**
     * 把一次 `Accept` 排进队列。
     *
     * @param deliveryId 活动 id（用于幂等：同一 `(inbox, activityId)` 只会有一条待发）
     */
    suspend fun enqueueFollowAccept(inboxUri: String, deliveryId: String, acceptJson: String): ActivityPubDeliveryQueue.Pending =
        queue.enqueue(inboxUri = inboxUri, activityId = deliveryId, payload = acceptJson, nowMs = clock())

    /** 跑一轮投递，返回本轮统计（供日志/指标）。 */
    suspend fun pumpDeliveries(limit: Int = ActivityPubDeliveryQueue.DEFAULT_DUE_LIMIT): ActivityPubDeliveryWorker.Result =
        deliveryWorker.runOnce(limit)

    /** 当前积压条数（监控用）。 */
    suspend fun backlog(): Int = queue.size()

    /**
     * 接受一次 `Follow`：解析对方 inbox → 生成 `Accept` → 排进待发队列。
     *
     * @return `true` 表示已入队（随后由 [pumpDeliveries] 真正发出）；
     *   `false` 表示**没有入队**（未配置解析器 / 解析失败 / 地址不合法），调用方据此只记日志、不改响应码。
     */
    suspend fun acceptFollow(
        follow: ActivityPubActivities.FollowActivity,
        channelActorUri: String,
        acceptId: String,
    ): Boolean {
        val resolver = actorInboxResolver ?: return false
        val inbox = resolver(follow.actorUri)?.takeIf { it.startsWith("https://") } ?: return false
        val acceptJson = ActivityPubActivities.buildAccept(
            follow = follow,
            channelActorUri = channelActorUri,
            acceptId = acceptId,
        )
        queue.enqueue(inboxUri = inbox, activityId = acceptId, payload = acceptJson, nowMs = clock())
        return true
    }

    /**
     * 主动关注对端 actor（B1 第二十六片）。
     *
     * 与 [acceptFollow] 对称：先解析对方 `inbox`，再把 `Follow` 排进待发队列。
     * 对端回 `Accept` 时由入站流水线解析成 `Outcome.Accepted(accept = ...)`。
     *
     * @return `true` 表示已入队；`false` 表示未配置解析器或地址不合法（**不猜地址**）。
     */
    suspend fun followRemote(
        remoteActorUri: String,
        ourActorUri: String,
        followId: String,
    ): Boolean {
        val resolver = actorInboxResolver ?: return false
        val inbox = resolver(remoteActorUri)?.takeIf { it.startsWith("https://") } ?: return false
        val body = ActivityPubActivities.buildFollow(
            actorUri = ourActorUri,
            objectUri = remoteActorUri,
            followId = followId,
        ) ?: return false
        queue.enqueue(inboxUri = inbox, activityId = followId, payload = body, nowMs = clock())
        return true
    }
}
