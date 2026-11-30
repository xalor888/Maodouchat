package com.maodouchat.domain.messaging

/**
 * 发件箱的「放弃」终态判据。纯逻辑：不碰 DAO、不碰时钟，调用方把消息上的
 * `attempts` / `createdAt` 与当前时刻传进来。
 *
 * 背景：重试策略（[OutboxRetryPolicy]）只决定「怎么再试一次」，没有终止条件——
 * 一条永久失败的消息会每 5 分钟重试一次、永远占着 outbox 槽位，用户界面上就是
 * 一个永远转圈的发送中图标。这里补上「什么时候该停止重试」。
 *
 * 两条独立判据，任一满足即放弃：
 * - 失败次数达到 [MAX_SEND_ATTEMPTS]（与 Sender Key 网络重试的 8 次对齐）；
 * - 消息入队已满 [MAX_AGE_MS]（挂了 24 小时的消息再重试也没有意义）。
 *
 * 「哪些错误永不重试」不在这里——那是 [OutboxFailurePolicy.isPermanentFailure]。
 */
object OutboxGiveUpPolicy {
    /** 连续失败到第 8 次即放弃；与 `SenderKeyRetryPolicy.MAX_ATTEMPTS_NETWORK` 对齐。 */
    const val MAX_SEND_ATTEMPTS = 8

    /** 入队满 24 小时即放弃，不再无限期重试。 */
    const val MAX_AGE_MS = 24L * 60L * 60L * 1_000L

    /**
     * @param attempts 含本次失败在内的失败次数（调用方传 `message.attempts + 1`）。
     * @param createdAt 出箱行的入队时刻。
     * @param now 当前时刻；时钟回拨导致 `now < createdAt` 时按「未超龄」处理。
     */
    fun shouldGiveUp(attempts: Int, createdAt: Long, now: Long): Boolean =
        attempts >= MAX_SEND_ATTEMPTS || now - createdAt >= MAX_AGE_MS
}
