package com.maodouchat.server.plugins

/**
 * 入站联邦请求的**重放去重**（B1 第三片）。
 *
 * HTTP Signature + `Date` 窗口只能把重放限制在 5 分钟内，**不能阻止**攻击者在窗口内
 * 把同一个合法请求原样重发多次。本类用「一次性票据」补上这一层。
 *
 * ## 设计取舍
 * - **进程内存 + TTL**：不落库、不引入迁移。代价是**多实例部署时各实例独立去重**
 *   （同一请求打到不同实例仍可能各执行一次）。对当前单容器/lite 档足够；多节点时要换成
 *   共享存储（Redis 或表）。这一限制写在这里，避免被误读为"已支持集群"。
 * - **容量上限 + 最旧淘汰**：避免被海量伪造请求撑爆内存。淘汰只影响"更早的重复可能放行"，
 *   不会影响正确性方向（宁可放行也不误杀正常请求）。
 * - **键由调用方决定**（建议用 `keyId + signature` 的 SHA-256 摘要），本类不解释语义。
 *
 * ## 线程安全
 * 所有公开方法 `@Synchronized`；调用发生在请求处理线程，不在协程调度器里跑长任务。
 */
/**
 * 重放票据的抽象：入站流水线只依赖它，因此进程内实现（本文件的 [ActivityPubReplayGuard]）
 * 与数据库实现（`DbActivityPubReplayGuard`）可以互换，不必改流水线。
 */
interface ReplayGuard {
    suspend fun accept(guardKey: String): Boolean
}

class ActivityPubReplayGuard(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) : ReplayGuard {
    private val lock = Any()
    private val seen = object : LinkedHashMap<String, Long>(64, 0.75f, false) {}

    /**
     * 记录一次票据并返回是否**首次**出现。
     *
     * @return `true` = 首次（可以继续处理）；`false` = TTL 内重复（应拒绝，通常 401/409）。
     *   空白键一律 `false`（调用方没给票据就不该放行）。
     */
    override suspend fun accept(guardKey: String): Boolean = synchronized(lock) {
        if (guardKey.isBlank()) return false
        val now = clock()
        purgeExpired(now)
        val previous = seen[guardKey]
        if (previous != null && now - previous < ttlMs) return@synchronized false
        seen[guardKey] = now
        while (seen.size > maxEntries) {
            val oldest = seen.keys.firstOrNull() ?: break
            seen.remove(oldest)
        }
        true
    }

    /** 当前记录条数（诊断/测试用）。 */
    fun size(): Int = synchronized(lock) { seen.size }

    private fun purgeExpired(now: Long) {
        val iterator = seen.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value >= ttlMs) iterator.remove()
        }
    }

    companion object {
        /** 默认容量：10 分钟窗口内 20k 条足以覆盖正常联邦流量。 */
        const val DEFAULT_MAX_ENTRIES: Int = 20_000

        /** 默认 TTL：与 [ActivityPubSignature.DEFAULT_CLOCK_TOLERANCE_SECONDS] 同量级并留余量。 */
        const val DEFAULT_TTL_MS: Long = 10L * 60L * 1000L
    }
}
