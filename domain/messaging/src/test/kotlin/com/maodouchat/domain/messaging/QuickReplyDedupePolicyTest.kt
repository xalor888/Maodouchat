package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuickReplyDedupePolicyTest {

    @Test
    fun `previous boot elapsed timestamp does not suppress after restart`() {
        // 上一轮进程留下的 elapsedRealtime 远大于重启后的 now：负差不能算重复。
        assertFalse(QuickReplyPolicy.isDuplicateWithinWindow(lastSentAt = 10_000L, now = 1_000L))
    }

    @Test
    fun `clock rollback negative delta does not suppress`() {
        assertFalse(QuickReplyPolicy.isDuplicateWithinWindow(lastSentAt = 2_000L, now = 1_000L))
    }

    @Test
    fun `never recorded timestamp allows the first reply`() {
        assertFalse(QuickReplyPolicy.isDuplicateWithinWindow(lastSentAt = 0L, now = 1_000L))
    }

    @Test
    fun `same phrase inside the window is suppressed`() {
        assertTrue(QuickReplyPolicy.isDuplicateWithinWindow(lastSentAt = 1_000L, now = 1_001L))
    }

    @Test
    fun `window boundary follows the existing strict-less-than semantics`() {
        assertFalse(
            QuickReplyPolicy.isDuplicateWithinWindow(
                lastSentAt = 1_000L,
                now = 1_000L + QuickReplyPolicy.DEDUPE_WINDOW_MS,
            )
        )
    }

    @Test
    fun `memory store suppresses only the same key inside the window`() {
        var now = 1_000L
        val store = QuickReplyDedupeStore(clock = { now })
        val first = QuickReplyPolicy.dedupeKey("owner", "chat", "收到")
        val second = QuickReplyPolicy.dedupeKey("owner", "chat", "好的")

        assertFalse(store.shouldSuppress(first))
        store.remember(first)
        now = 1_001L
        assertTrue(store.shouldSuppress(first))
        assertFalse(store.shouldSuppress(second))

        now = 1_000L + QuickReplyPolicy.DEDUPE_WINDOW_MS
        assertFalse(store.shouldSuppress(first))
    }

    @Test
    fun `restarted process starts with an empty in-memory store`() {
        val key = QuickReplyPolicy.dedupeKey("owner", "chat", "收到")
        val beforeRestart = QuickReplyDedupeStore(clock = { 10_000L })
        beforeRestart.remember(key)
        assertTrue(beforeRestart.shouldSuppress(key))

        val afterRestart = QuickReplyDedupeStore(clock = { 1_000L })
        assertFalse(afterRestart.shouldSuppress(key))
    }
}
