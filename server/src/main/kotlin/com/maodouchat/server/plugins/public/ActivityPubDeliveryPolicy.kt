package com.maodouchat.server.plugins

/**
 * 出站联邦投递的**重试策略**（B1 最后一块的策略部分；表与迁移另做）。
 *
 * 纯计算：给定已尝试次数与当前时间，算出下一次尝试的时间点或判定放弃。
 *
 * ## 策略
 * - 指数退避：`base * 2^attempts`，从 30 秒起；
 * - 单次上限 [MAX_DELAY_MS]（1 小时）——避免后期退避到"等于永不重试"；
 * - 最多 [MAX_ATTEMPTS] 次（含首次），超过即**永久放弃**并把原因交给调用方记录；
 * - 加入 **±10% 抖动**（由调用方传入的 `jitter` 决定符号与幅度），避免大量实例在同一秒重试造成尖峰。
 *
 * ## 为什么把抖动做成注入参数
 * 让策略保持**确定性可单测**，而生产由调用方传随机值。测试里传固定值即可断言精确时间点。
 */
object ActivityPubDeliveryPolicy {

    /** 首次重试的基准间隔。 */
    const val BASE_DELAY_MS: Long = 30_000L

    /** 单次最大间隔。 */
    const val MAX_DELAY_MS: Long = 60L * 60L * 1000L

    /**
     * 最大尝试次数（含首次投递）。
     *
     * 取 10 是为了让 [MAX_DELAY_MS] 真正生效：8 次以内指数增长仍未触顶（30s→1.92M ms），
     * 若取 8 则"单次上限"永远是死代码——这种"看似有保护、实则永不触发"的配置要避免。
     */
    const val MAX_ATTEMPTS: Int = 10

    /** 决策结果。 */
    sealed interface Decision {
        /** 安排下一次尝试。 */
        data class Retry(val attemptNumber: Int, val delayMs: Long, val nextAttemptAtMs: Long) : Decision

        /** 放弃：[reason] 供日志/指标使用。 */
        data class GiveUp(val attempts: Int, val reason: Reason) : Decision
    }

    enum class Reason {
        /** 达到最大尝试次数。 */
        ATTEMPTS_EXHAUSTED,
    }

    /**
     * @param attemptsSoFar 已失败的尝试次数（首次失败后传 1）
     * @param nowMs 当前时间
     * @param jitter 抖动比例，取值 `[-0.1, 0.1]`，超出范围会被夹紧
     */
    fun nextDecision(attemptsSoFar: Int, nowMs: Long, jitter: Double = 0.0): Decision {
        if (attemptsSoFar <= 0) {
            // 首次投递：立即进行，不走本策略
            return Decision.Retry(attemptNumber = 1, delayMs = 0L, nextAttemptAtMs = nowMs)
        }
        if (attemptsSoFar >= MAX_ATTEMPTS) {
            return Decision.GiveUp(attempts = attemptsSoFar, reason = Reason.ATTEMPTS_EXHAUSTED)
        }
        val exponent = (attemptsSoFar - 1).coerceAtMost(20)
        val raw = BASE_DELAY_MS shl exponent
        val clamped = raw.coerceAtMost(MAX_DELAY_MS)
        val safeJitter = jitter.coerceIn(-MAX_JITTER, MAX_JITTER)
        val withJitter = (clamped * (1.0 + safeJitter)).toLong().coerceIn(1L, MAX_DELAY_MS)
        return Decision.Retry(
            attemptNumber = attemptsSoFar + 1,
            delayMs = withJitter,
            nextAttemptAtMs = nowMs + withJitter,
        )
    }

    private const val MAX_JITTER = 0.1
}
