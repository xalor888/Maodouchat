package com.maodouchat.server.service

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 登录尝试门禁的 oracle：5 次失败锁定 15 分钟、按账号+IP 隔离、过期清除、
// sweep 节流。生产侧见 LoginAttemptGate.kt，时钟可注入，故全程用假时钟。
private class GateOracle244 {
    private data class Entry(var fails: Int, var lockUntil: Long, var lastFailureAt: Long)

    private val locks = HashMap<String, Entry>()
    private var lastSweepAt = 0L

    fun key(email: String, ip: String) = "$email|$ip"

    fun isLocked(k: String, now: Long) = (locks[k]?.lockUntil ?: 0L) > now

    fun sweep(now: Long) {
        val last = lastSweepAt
        if (now - last > 60_000L) {
            lastSweepAt = now
            val cutoff = now - LoginAttemptGate.LOCK_MS - 60_000L
            locks.entries.removeIf { it.value.lastFailureAt <= cutoff }
        }
    }

    fun recordFailure(email: String, ip: String, now: Long) {
        sweep(now)
        val e = locks.getOrPut(key(email, ip)) { Entry(0, 0L, now) }
        e.lastFailureAt = now
        e.fails += 1
        if (e.fails >= LoginAttemptGate.MAX_FAILS) e.lockUntil = now + LoginAttemptGate.LOCK_MS
    }

    fun clear(k: String) {
        locks.remove(k)
    }

    fun clearIfExpired(k: String, now: Long) {
        val e = locks[k] ?: return
        if (e.lockUntil > 0L && e.lockUntil <= now) locks.remove(k)
    }

    fun size() = locks.size
}

class LoginAttemptGateFuzzTest {

    @Test
    fun `randomGateSequenceMatchesOracle`() {
        val random = Random(24410)
        val emails = listOf("a@x.com", "b@x.com", "c@x.com", "")
        val ips = listOf("1.1.1.1", "2.2.2.2", "10.0.0.1")
        repeat(200) {
            var now = random.nextLong(0L, 10_000L)
            val gate = LoginAttemptGate(clock = { now })
            val oracle = GateOracle244()
            val keys = HashSet<String>()
            repeat(random.nextInt(5, 31)) {
                now += random.nextLong(0L, 120_000L)
                val email = emails[random.nextInt(emails.size)]
                val ip = ips[random.nextInt(ips.size)]
                val k = oracle.key(email, ip)
                keys += k
                when (random.nextInt(5)) {
                    0 -> {
                        gate.recordFailure(email, ip, now)
                        oracle.recordFailure(email, ip, now)
                    }
                    1 -> {
                        gate.clear(k)
                        oracle.clear(k)
                    }
                    2 -> {
                        gate.clearIfExpired(k, now)
                        oracle.clearIfExpired(k, now)
                    }
                    3 -> {
                        gate.sweep(now)
                        oracle.sweep(now)
                    }
                    else -> {
                        // 仅观测：登录成功清计数，等价于 clear
                        gate.clear(k)
                        oracle.clear(k)
                    }
                }
                assertEquals(oracle.size(), gate.snapshotSize())
                for (seen in keys) assertEquals(oracle.isLocked(seen, now), gate.isLocked(seen, now))
            }
        }
    }

    @Test
    fun `lockoutBoundaryPins`() {
        var now = 1_000_000L
        val gate = LoginAttemptGate(clock = { now })
        val k = gate.key("a@x.com", "1.1.1.1")
        repeat(4) { gate.recordFailure("a@x.com", "1.1.1.1", now) }
        assertFalse(gate.isLocked(k, now))
        gate.recordFailure("a@x.com", "1.1.1.1", now)
        assertTrue(gate.isLocked(k, now))
        // 锁定 15 分钟：到期前 1ms 仍锁，到期整点即放
        assertTrue(gate.isLocked(k, now + LoginAttemptGate.LOCK_MS - 1))
        assertFalse(gate.isLocked(k, now + LoginAttemptGate.LOCK_MS))
        // 同账号换 IP 不受影响；成功登录清计数
        assertFalse(gate.isLocked(gate.key("a@x.com", "2.2.2.2"), now))
        gate.clear(k)
        assertFalse(gate.isLocked(k, now))
        assertEquals(0, gate.snapshotSize())
    }

    @Test
    fun `clearIfExpiredPins`() {
        var now = 2_000_000L
        val gate = LoginAttemptGate(clock = { now })
        val k = gate.key("b@x.com", "1.1.1.1")
        // 从未锁定（lockUntil=0）的条目不得被 clearIfExpired 清掉，否则计数永不清零
        repeat(3) { gate.recordFailure("b@x.com", "1.1.1.1", now) }
        gate.clearIfExpired(k, now + 10_000_000L)
        assertEquals(1, gate.snapshotSize())
        repeat(2) { gate.recordFailure("b@x.com", "1.1.1.1", now) }
        assertTrue(gate.isLocked(k, now))
        // 锁过期后清掉
        gate.clearIfExpired(k, now + LoginAttemptGate.LOCK_MS)
        assertEquals(0, gate.snapshotSize())
        assertFalse(gate.isLocked(k, now + LoginAttemptGate.LOCK_MS))
    }

    @Test
    fun `sweepThrottleAndCleanupPins`() {
        var now = 3_000_000L
        val gate = LoginAttemptGate(clock = { now })
        val stale = gate.key("s@x.com", "1.1.1.1")
        val fresh = gate.key("f@x.com", "1.1.1.1")
        gate.recordFailure("s@x.com", "1.1.1.1", now)
        now += 30_000L // 距上次 sweep 30 秒：f 的 recordFailure 不触发 sweep
        gate.recordFailure("f@x.com", "1.1.1.1", now)
        assertEquals(2, gate.snapshotSize())
        // 60 秒内第二次 sweep 是空操作：两个条目都在
        gate.sweep(now)
        gate.sweep(now + 30_000L)
        assertEquals(2, gate.snapshotSize())
        // 970 秒后 sweep：陈旧条目（lastFailureAt <= now-960000）清掉，新鲜的留着
        now += 940_000L // now = 3_970_000，切点 3_010_000：s 在 3_000_000，陈旧；f 在 3_030_000，新鲜
        gate.sweep(now)
        assertEquals(1, gate.snapshotSize())
        assertFalse(gate.isLocked(stale, now))
        assertFalse(gate.isLocked(fresh, now))
    }
}
