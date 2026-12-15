package com.maodouchat.server.service

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * P1-SRV-05 缺口3：账号级敏感操作频控门禁。
 *
 * 用于改密 / 删号 / 设备重置等需要当前凭证的敏感操作。与 [LoginAttemptGate]
 * 的区别：
 * - 按 **账号 ID** 计数，不按 IP 隔离（这些操作已通过 JWT 认证，攻击面是凭证
 *   暴破而非源 IP 轮换）。
 * - **低阈值**：默认 3 次失败即锁定 15 分钟，比普通登录的 5 次更严格——
 *   改密/删号一旦被爆破，后果远大于登录失败。
 *
 * 超限返回统一错误，不泄露具体哪一步被限。
 *
 * @param clock 可注入时钟（单测用假时钟；生产默认系统时间）。
 */
class AccountSecurityActionGate(
    private val maxFails: Int = MAX_FAILS,
    private val lockMs: Long = LOCK_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val lockouts = ConcurrentHashMap<String, Lockout>()
    private val lastSweepAt = AtomicLong(0L)

    fun key(userId: String): String = userId

    fun isLocked(userId: String, now: Long = clock()): Boolean =
        lockouts[userId]?.lockUntil?.let { it > now } ?: false

    /** 仅清除「确实锁定过且已过期」的条目；lockUntil=0 表示从未锁定，不得移除。 */
    fun clearIfExpired(userId: String, now: Long = clock()) {
        val lock = lockouts[userId] ?: return
        if (lock.lockUntil > 0L && lock.lockUntil <= now) lockouts.remove(userId)
    }

    /** 操作成功：清除失败计数。 */
    fun clear(userId: String) {
        lockouts.remove(userId)
    }

    /** 记录一次凭证失败；达到阈值则锁定。 */
    fun recordFailure(userId: String, now: Long = clock()) {
        sweep(now)
        lockouts.compute(userId) { _, existing ->
            val lock = existing ?: Lockout(0, 0L, now)
            lock.lastFailureAt = now
            lock.fails += 1
            if (lock.fails >= maxFails) {
                lock.lockUntil = now + lockMs
                securityLogger.warn(
                    "Account security action locked [userId={}] after {} failures for {}ms",
                    userId, maxFails, lockMs,
                )
            }
            lock
        }
    }

    /** 周期清理过期锁定条目，避免内存无界增长（最多 1 分钟执行一次）。 */
    fun sweep(now: Long = clock()) {
        val lastSweep = lastSweepAt.get()
        if (now - lastSweep > SWEEP_INTERVAL_MS && lastSweepAt.compareAndSet(lastSweep, now)) {
            val staleCutoff = now - lockMs - SWEEP_GRACE_MS
            lockouts.entries.removeIf { it.value.lastFailureAt <= staleCutoff }
        }
    }

    companion object {
        const val MAX_FAILS = 3
        const val LOCK_MS = 15L * 60L * 1000L
        private const val SWEEP_INTERVAL_MS = 60_000L
        private const val SWEEP_GRACE_MS = 60_000L
        private val securityLogger = org.slf4j.LoggerFactory.getLogger("AccountSecurityAction")
    }
}
