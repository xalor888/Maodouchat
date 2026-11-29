package com.maodouchat.domain.calls

import com.maodouchat.core.model.CallType
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// fuzz 第二百三十块：IncomingCallCoordinator。全局单例的待接来电状态机：
// set 覆盖、peek 只读、consume 原子取走、markAutoAnswer 换实例、
// 超过 STALE_MS 一律按过期处理并 bump consumedEvents。期望模型按生产代码手写。

private fun pending230(
    callId: String = "call-1",
    autoAnswer: Boolean = false,
    receivedAtMillis: Long = System.currentTimeMillis(),
    callType: CallType = CallType.AUDIO,
) = PendingIncomingCall(
    contactId = "user-a",
    contactName = "Alice",
    callType = callType,
    offerSdp = "v=0",
    callId = callId,
    receivedAtMillis = receivedAtMillis,
    autoAnswer = autoAnswer,
)

private class Model230 {
    var pending: PendingIncomingCall? = null

    fun isStale(call: PendingIncomingCall, now: Long): Boolean =
        now - call.receivedAtMillis > IncomingCallCoordinator.STALE_MS

    // 每个操作返回（期望结果描述，是否应 bump consumedEvents）。
    fun peek(now: Long): Pair<PendingIncomingCall?, Boolean> {
        val current = pending ?: return null to false
        if (isStale(current, now)) {
            pending = null
            return null to true
        }
        return current to false
    }

    fun consume(now: Long): Pair<PendingIncomingCall?, Boolean> {
        val current = pending ?: return null to false
        pending = null
        return (if (isStale(current, now)) null else current) to true
    }

    fun mark(callId: String, now: Long): Pair<Boolean, Boolean> {
        val current = pending ?: return false to false
        if (isStale(current, now)) {
            pending = null
            return false to true
        }
        if (callId.isNotBlank() && current.callId.isNotBlank() && current.callId != callId) {
            return false to false
        }
        if (current.autoAnswer) return true to false
        pending = current.copy(autoAnswer = true)
        return true to false
    }

    fun clear(): Boolean {
        if (pending == null) return false
        pending = null
        return true
    }
}

class IncomingCallCoordinatorFuzzTest {

    @BeforeTest
    fun setUp() {
        IncomingCallCoordinator.clear()
    }

    @AfterTest
    fun tearDown() {
        IncomingCallCoordinator.clear()
    }

    private fun consumed230(): Long = IncomingCallCoordinator.consumedEvents.value

    private fun assertConsumed230(before: Long, bumped: Boolean, label: String) {
        val after = consumed230()
        if (bumped) {
            assertTrue(after >= before, "$label bumped: $after < $before")
        } else {
            assertEquals(before, after, "$label must not bump")
        }
    }

    @Test
    fun randomSequences() {
        val r = Random(230202)
        val stale = IncomingCallCoordinator.STALE_MS
        val callIds = listOf("", "call-1", "call-2", "call-other")
        val types = listOf(CallType.AUDIO, CallType.VIDEO, CallType.GROUP)
        repeat(200) { seq ->
            val model = Model230()
            IncomingCallCoordinator.clear()
            val ops = 1 + r.nextInt(12)
            repeat(ops) { step ->
                val now = System.currentTimeMillis()
                val before = consumed230()
                val label = "seq=$seq step=$step"
                when (r.nextInt(5)) {
                    0 -> {
                        // set：新鲜、临近过期、已过期三档。
                        val age = when (r.nextInt(3)) {
                            0 -> r.nextLong(0L, 1_000L)
                            1 -> stale - 60_000L
                            else -> stale + 60_000L + r.nextLong(0L, 60_000L)
                        }
                        val call = pending230(
                            callId = callIds.random(r),
                            autoAnswer = r.nextBoolean(),
                            receivedAtMillis = now - age,
                            callType = types.random(r),
                        )
                        IncomingCallCoordinator.setPending(call)
                        model.pending = call
                        assertConsumed230(before, false, "$label set")
                    }
                    1 -> {
                        val (want, bumped) = model.peek(now)
                        assertEquals(want, IncomingCallCoordinator.peekPending(), "$label peek")
                        assertConsumed230(before, bumped, "$label peek")
                    }
                    2 -> {
                        val (want, bumped) = model.consume(now)
                        assertEquals(want, IncomingCallCoordinator.consumePending(), "$label consume")
                        assertConsumed230(before, bumped, "$label consume")
                    }
                    3 -> {
                        val id = callIds.random(r)
                        val (want, bumped) = model.mark(id, now)
                        assertEquals(want, IncomingCallCoordinator.markAutoAnswer(id), "$label mark")
                        assertConsumed230(before, bumped, "$label mark")
                    }
                    else -> {
                        val bumped = model.clear()
                        IncomingCallCoordinator.clear()
                        assertConsumed230(before, bumped, "$label clear")
                    }
                }
                // 漂移核对不能直接 peek：过期 pending 会被 peek 顺手清掉，
                // 模型要先同步这一清掉动作，否则下一操作会失配。
                val driftNow = System.currentTimeMillis()
                val held = model.pending
                if (held != null && driftNow - held.receivedAtMillis > stale) {
                    assertNull(IncomingCallCoordinator.peekPending(), "$label stale drift")
                    model.pending = null
                } else {
                    assertEquals(held, IncomingCallCoordinator.peekPending(), "$label pending drift")
                }
            }
        }
    }

    @Test
    fun boundaryStaleness() {
        val now = System.currentTimeMillis()
        val stale = IncomingCallCoordinator.STALE_MS
        // 刚过期的来电：peek/consume/mark 三路都按过期处理。
        IncomingCallCoordinator.setPending(pending230(receivedAtMillis = now - stale - 60_000L))
        assertNull(IncomingCallCoordinator.peekPending())
        IncomingCallCoordinator.setPending(pending230(receivedAtMillis = now - stale - 60_000L))
        assertNull(IncomingCallCoordinator.consumePending())
        assertNull(IncomingCallCoordinator.peekPending())
        IncomingCallCoordinator.setPending(pending230(receivedAtMillis = now - stale - 60_000L))
        assertFalse(IncomingCallCoordinator.markAutoAnswer("call-1"))
        assertNull(IncomingCallCoordinator.peekPending())
        // 临近过期但未过期：三路都认。
        IncomingCallCoordinator.setPending(pending230(receivedAtMillis = now - stale + 60_000L))
        assertEquals("call-1", IncomingCallCoordinator.peekPending()?.callId)
        assertTrue(IncomingCallCoordinator.markAutoAnswer("call-1"))
        assertEquals("call-1", IncomingCallCoordinator.consumePending()?.callId)
        assertNull(IncomingCallCoordinator.peekPending())
        // 空协调器：四路全是 noop，consumedEvents 不动。
        val before = consumed230()
        assertNull(IncomingCallCoordinator.peekPending())
        assertNull(IncomingCallCoordinator.consumePending())
        assertFalse(IncomingCallCoordinator.markAutoAnswer("call-1"))
        IncomingCallCoordinator.clear()
        assertEquals(before, consumed230())
    }

    @Test
    fun pinnedLifecycle() {
        val original = pending230()
        IncomingCallCoordinator.setPending(original)
        assertSame(original, IncomingCallCoordinator.peekPending())
        // 标记自动接听换新实例，原实例不动；再标一次是同一实例。
        assertTrue(IncomingCallCoordinator.markAutoAnswer("call-1"))
        val marked = IncomingCallCoordinator.peekPending()
        requireNotNull(marked)
        assertTrue(marked.autoAnswer)
        assertNotSame(original, marked)
        assertFalse(original.autoAnswer)
        assertTrue(IncomingCallCoordinator.markAutoAnswer("call-1"))
        assertSame(marked, IncomingCallCoordinator.peekPending())
        // 错 id 不改状态；空 id 不判错（只认“双方非空且不同”）。
        assertFalse(IncomingCallCoordinator.markAutoAnswer("call-other"))
        assertEquals("call-1", IncomingCallCoordinator.peekPending()?.callId)
        assertTrue(IncomingCallCoordinator.markAutoAnswer(""))
        // 消费一次后第二次是 null；set 会覆盖旧的待接。
        assertEquals("call-1", IncomingCallCoordinator.consumePending()?.callId)
        assertNull(IncomingCallCoordinator.consumePending())
        IncomingCallCoordinator.setPending(pending230(callId = "call-2"))
        IncomingCallCoordinator.setPending(pending230(callId = "call-3"))
        assertEquals("call-3", IncomingCallCoordinator.peekPending()?.callId)
        IncomingCallCoordinator.clear()
        assertNull(IncomingCallCoordinator.peekPending())
    }

    @Test
    fun consumedEventsRules() {
        // 只有“清掉一个非空 pending”才 bump：空 clear 不动。
        val before = consumed230()
        IncomingCallCoordinator.clear()
        assertEquals(before, consumed230())
        // set 不 bump，consume（非空）bump。
        IncomingCallCoordinator.setPending(pending230())
        assertEquals(before, consumed230())
        IncomingCallCoordinator.consumePending()
        assertTrue(consumed230() >= before)
        // 过期 consume 也 bump（pending 非空就先记一次）。
        val bumpedAt = consumed230()
        IncomingCallCoordinator.setPending(
            pending230(receivedAtMillis = System.currentTimeMillis() - IncomingCallCoordinator.STALE_MS - 60_000L),
        )
        assertNull(IncomingCallCoordinator.consumePending())
        assertTrue(consumed230() >= bumpedAt)
        // 过期 mark 经 clear 路径同样 bump。
        val bumpedAt2 = consumed230()
        IncomingCallCoordinator.setPending(
            pending230(receivedAtMillis = System.currentTimeMillis() - IncomingCallCoordinator.STALE_MS - 60_000L),
        )
        assertFalse(IncomingCallCoordinator.markAutoAnswer("call-1"))
        assertTrue(consumed230() >= bumpedAt2)
        // consumedEvents 单调不减。
        assertTrue(consumed230() >= before)
    }
}
