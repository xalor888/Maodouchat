package com.maodouchat.domain.conversation

import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

private class Stop217 : RuntimeException("stop217")

private data class HeartbeatCase217(
    val chatId: String,
    val lastActivityAt: Long?,
    val expired: Boolean,
    val readFails: Boolean,
    val destroyFails: Boolean,
    val touchFailsAt: Int, // 0 = 从不抛
    val sleepFailsAt: Int, // 0 = 从不抛
    val cycles: Int, // 哨兵 sleep 出现前先睡几轮，>= 1
    val intervalMs: Long,
)

private fun heartbeatOracle217(p: HeartbeatCase217): Pair<List<String>, String> {
    val events = mutableListOf<String>()
    var touches = 0
    var sleeps = 0
    events += "read:${p.chatId}"
    // 先取局部量再判空：跨模块公开属性的 != null 检查后不能 smart cast，
    // 这里是自有数据类，仍按同一写法，避免以后抄错。
    val last = p.lastActivityAt
    if (!p.readFails && last != null) {
        events += "isExpired:${p.chatId}:$last"
        if (p.expired) events += "destroy:${p.chatId}"
    }
    while (true) {
        touches++
        events += "touch:${p.chatId}"
        if (p.touchFailsAt != 0 && touches == p.touchFailsAt) return events to "fail:touch broken"
        sleeps++
        events += "sleep:${p.intervalMs}"
        if (p.sleepFailsAt != 0 && sleeps == p.sleepFailsAt) return events to "fail:sleep broken"
        if (sleeps >= p.cycles) return events to "stop"
    }
}

private suspend fun heartbeatProd217(p: HeartbeatCase217): Pair<List<String>, String> {
    val events = mutableListOf<String>()
    var touches = 0
    var sleeps = 0
    val outcome = try {
        SecretChatActivityHeartbeatPolicy.run(
            chatId = p.chatId,
            readLastActivityAt = {
                events += "read:${p.chatId}"
                if (p.readFails) error("db locked")
                p.lastActivityAt
            },
            isExpired = { _, at ->
                events += "isExpired:${p.chatId}:$at"
                p.expired
            },
            destroy = {
                events += "destroy:${p.chatId}"
                if (p.destroyFails) error("cache already gone")
            },
            touch = {
                events += "touch:${p.chatId}"
                touches++
                if (p.touchFailsAt != 0 && touches == p.touchFailsAt) error("touch broken")
            },
            intervalMs = p.intervalMs,
            sleep = { ms ->
                events += "sleep:$ms"
                sleeps++
                if (p.sleepFailsAt != 0 && sleeps == p.sleepFailsAt) error("sleep broken")
                if (sleeps >= p.cycles) throw Stop217()
            },
        )
        "returned"
    } catch (e: Stop217) {
        "stop"
    } catch (e: IllegalStateException) {
        "fail:${e.message}"
    }
    return events to outcome
}

private val CHAT_IDS217 = listOf("c_secret", "", "c1", "chat with spaces", "🔒")
private val LAST_ACTIVITY217 = listOf<Long?>(null, 0L, 1L, 10L, -1L, Long.MIN_VALUE, Long.MAX_VALUE, 1_700_000_000_000L)
private val INTERVALS217 = listOf(0L, 1L, 1_000L, 60_000L, -1L, 60_001L)

private fun randomHeartbeatCase217(r: Random): HeartbeatCase217 {
    val cycles = r.nextInt(4) + 1
    return HeartbeatCase217(
        chatId = CHAT_IDS217[r.nextInt(CHAT_IDS217.size)],
        lastActivityAt = LAST_ACTIVITY217[r.nextInt(LAST_ACTIVITY217.size)],
        expired = r.nextBoolean(),
        readFails = r.nextInt(4) == 0,
        destroyFails = r.nextInt(4) == 0,
        touchFailsAt = if (r.nextInt(3) == 0) r.nextInt(cycles + 2) else 0,
        sleepFailsAt = if (r.nextInt(3) == 0) r.nextInt(cycles + 2) else 0,
        cycles = cycles,
        intervalMs = INTERVALS217[r.nextInt(INTERVALS217.size)],
    )
}

private fun boundaryHeartbeatCase217(r: Random): HeartbeatCase217 {
    val base = HeartbeatCase217(
        chatId = "c_secret", lastActivityAt = 10L, expired = false,
        readFails = false, destroyFails = false,
        touchFailsAt = 0, sleepFailsAt = 0, cycles = 2,
        intervalMs = SecretChatActivityHeartbeatPolicy.HEARTBEAT_INTERVAL_MS,
    )
    return when (r.nextInt(22)) {
        0 -> base.copy(lastActivityAt = null)
        1 -> base.copy(lastActivityAt = null, expired = true)
        2 -> base.copy(lastActivityAt = 0L, expired = true)
        3 -> base.copy(lastActivityAt = Long.MIN_VALUE, expired = true)
        4 -> base.copy(lastActivityAt = Long.MAX_VALUE, expired = true)
        5 -> base.copy(readFails = true)
        6 -> base.copy(readFails = true, expired = true)
        7 -> base.copy(expired = true)
        8 -> base.copy(expired = true, destroyFails = true)
        9 -> base.copy(expired = true, readFails = true, destroyFails = true)
        10 -> base.copy(touchFailsAt = 1)
        11 -> base.copy(touchFailsAt = 2)
        12 -> base.copy(touchFailsAt = 3)
        13 -> base.copy(sleepFailsAt = 1)
        14 -> base.copy(sleepFailsAt = 2)
        15 -> base.copy(touchFailsAt = 2, sleepFailsAt = 1)
        16 -> base.copy(cycles = 1)
        17 -> base.copy(cycles = 1, intervalMs = 0L)
        18 -> base.copy(intervalMs = -1L)
        19 -> base.copy(intervalMs = 1L)
        20 -> base.copy(chatId = "")
        else -> base.copy(chatId = "🔒", intervalMs = 1_000L)
    }
}

// ---------- tests ----------

class SecretChatActivityHeartbeatPolicyFuzzTest {

    @Test
    fun randomTraces() = runTest {
        val r = Random(217201)
        repeat(200) {
            val c = randomHeartbeatCase217(r)
            assertEquals(heartbeatOracle217(c), heartbeatProd217(c))
        }
    }

    @Test
    fun boundaryTraces() = runTest {
        val r = Random(217202)
        repeat(120) {
            val c = boundaryHeartbeatCase217(r)
            assertEquals(heartbeatOracle217(c), heartbeatProd217(c))
        }
    }

    @Test
    fun pinnedTraces() = runTest {
        // 期望轨迹按生产代码手算，不走 oracle；oracle 与生产都须与它一致。
        val pinned = listOf(
            HeartbeatCase217("c", 10L, true, false, false, 0, 0, 1, 60_000L) to (
                listOf("read:c", "isExpired:c:10", "destroy:c", "touch:c", "sleep:60000") to "stop"
            ),
            HeartbeatCase217("c", 10L, false, false, false, 0, 0, 2, 60_000L) to (
                listOf("read:c", "isExpired:c:10", "touch:c", "sleep:60000", "touch:c", "sleep:60000") to "stop"
            ),
            HeartbeatCase217("c", null, true, false, false, 0, 0, 1, 60_000L) to (
                listOf("read:c", "touch:c", "sleep:60000") to "stop"
            ),
            HeartbeatCase217("c", 10L, true, true, false, 0, 0, 1, 60_000L) to (
                listOf("read:c", "touch:c", "sleep:60000") to "stop"
            ),
            HeartbeatCase217("c", 10L, true, false, true, 0, 0, 1, 60_000L) to (
                listOf("read:c", "isExpired:c:10", "destroy:c", "touch:c", "sleep:60000") to "stop"
            ),
            HeartbeatCase217("c", 10L, false, false, false, 1, 0, 3, 60_000L) to (
                listOf("read:c", "isExpired:c:10", "touch:c") to "fail:touch broken"
            ),
            HeartbeatCase217("c", 10L, false, false, false, 0, 1, 3, 60_000L) to (
                listOf("read:c", "isExpired:c:10", "touch:c", "sleep:60000") to "fail:sleep broken"
            ),
            HeartbeatCase217("c", 10L, false, false, false, 2, 1, 3, 60_000L) to (
                listOf("read:c", "isExpired:c:10", "touch:c", "sleep:60000") to "fail:sleep broken"
            ),
            HeartbeatCase217("c", null, false, false, false, 0, 0, 2, 0L) to (
                listOf("read:c", "touch:c", "sleep:0", "touch:c", "sleep:0") to "stop"
            ),
            HeartbeatCase217("c", null, false, false, false, 0, 0, 1, -5L) to (
                listOf("read:c", "touch:c", "sleep:-5") to "stop"
            ),
            HeartbeatCase217("c", Long.MIN_VALUE, true, false, false, 0, 0, 1, 60_000L) to (
                listOf("read:c", "isExpired:c:-9223372036854775808", "destroy:c", "touch:c", "sleep:60000") to "stop"
            ),
            HeartbeatCase217("", 10L, false, false, false, 0, 0, 1, 60_000L) to (
                listOf("read:", "isExpired::10", "touch:", "sleep:60000") to "stop"
            ),
        )
        for ((c, expected) in pinned) {
            assertEquals(expected, heartbeatOracle217(c))
            assertEquals(expected, heartbeatProd217(c))
        }
    }
}
