package com.maodouchat.domain.messaging

/**
 * 发件箱的「放弃」终态判据。纯逻辑：不碰 DAO、不碰时钟，调用方把消息上的
 * `attempts` / `createdAt` 与当前时刻传进来。
 *
 * 背景：重试策略（[OutboxRetryPolicy]）只决定「怎么再试一次」，没有终止条件——
 * 一条永久失败的消息会每 5 分钟重试一次、永远占着 outbox 槽位，用户界面上就是
 * 一个永远转圈的发送中图标。这里补上「什么时候该停止重试」。
 *
 * 判据：
 * - 永久失败（调用方按 [OutboxFailurePolicy.isPermanentFailure] 判定后传入）立即放弃；
 * - 消息入队已满 [MAX_AGE_MS]（挂了 24 小时的消息再重试也没有意义）；
 * - 非瞬态失败达到 [MAX_SEND_ATTEMPTS]（与 Sender Key 网络重试的 8 次对齐）。
 *
 * 瞬态网络失败（[transientFailure]）不因次数放弃：断网不是「这条消息永远发不出去」，
 * 行必须留在 outbox，网络恢复后由既有 flush/wake 自动补发；只有 24 小时绝对年龄仍生效。
 *
 * 例外：`DEVICE_COVERAGE_MISMATCH` 表示 1:1 对方还没有 CONFIRMED 设备，等设备注册即可
 * 自愈，不适用上面两条判据——调用方必须保留 outbox 行，转入 [DEVICE_WAIT_RETRY_MS] 长退避。
 *
 * 「哪些错误永不重试」不在这里——那是 [OutboxFailurePolicy.isPermanentFailure]。
 */
object OutboxGiveUpPolicy {
    /**
     * 非瞬态失败连续到第 8 次即放弃；与 `SenderKeyRetryPolicy.MAX_ATTEMPTS_NETWORK` 对齐。
     * 瞬态网络失败不受这条约束，只有 [MAX_AGE_MS] 能终止它。
     */
    const val MAX_SEND_ATTEMPTS = 8

    /** 入队满 24 小时即放弃，不再无限期重试。 */
    const val MAX_AGE_MS = 24L * 60L * 60L * 1_000L

    /**
     * 「对方还没有可用加密设备」不是失败终态：设备随时可能注册，消息仍在 outbox 里排队，
     * 8 次快速重试后改为每 [DEVICE_WAIT_RETRY_MS] 复查一次。这样既不会对着一个必然
     * 409 的请求持续打转，设备注册后的下一次 flush 也能自然送达。
     */
    const val DEVICE_WAIT_RETRY_MS = 15L * 60L * 1_000L

    /** 服务端明确表示「1:1 收件人没有 CONFIRMED 设备」的稳定错误码。 */
    const val DEVICE_COVERAGE_MISMATCH = "DEVICE_COVERAGE_MISMATCH"

    /**
     * 气泡「等待对方设备」的显示门槛：快速重加密预算用尽、转入 15 分钟长退避之后才显示。
     * 与 [MAX_SEND_ATTEMPTS] 对齐；调整快速重试预算时必须复核这条 UI 语义，
     * 不能因为预算变小就把第 5 次普通瞬时失败误标成「对方无设备」。
     */
    const val DEVICE_WAIT_DISPLAY_MIN_ATTEMPTS = MAX_SEND_ATTEMPTS

    /** 该错误码属于「等设备注册即可自愈」，调用方必须保留 outbox 行、进入等待设备态。 */
    fun isRecoverableCoverageGap(serverCode: String?): Boolean =
        serverCode == RECOVERABLE_COVERAGE_MISMATCH

    internal const val RECOVERABLE_COVERAGE_MISMATCH = DEVICE_COVERAGE_MISMATCH

    /**
     * @param attempts 含本次失败在内的失败次数（调用方传 `message.attempts + 1`）。
     * @param createdAt 出箱行的入队时刻。
     * @param now 当前时刻；时钟回拨导致 `now < createdAt` 时按「未超龄」处理。
     * @param errorCode 服务端稳定错误码；覆盖缺口例外由它判定。
     * @param transientFailure 网络/超时/服务端暂时性故障：不因 attempts 放弃。
     * @param permanentFailure 调用方已按 [OutboxFailurePolicy.isPermanentFailure] 判定为永久失败。
     */
    fun shouldGiveUp(
        attempts: Int,
        createdAt: Long,
        now: Long,
        errorCode: String? = null,
        transientFailure: Boolean = false,
        permanentFailure: Boolean = false,
    ): Boolean {
        if (isRecoverableCoverageGap(errorCode)) return false
        if (permanentFailure) return true
        if (transientFailure) return now - createdAt >= MAX_AGE_MS
        return attempts >= MAX_SEND_ATTEMPTS || now - createdAt >= MAX_AGE_MS
    }
}
