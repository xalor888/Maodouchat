package com.maodouchat.domain.calls

import kotlin.test.Test
import kotlin.test.assertEquals

class CallSignalingOutboundCursorTest {

    @Test
    fun `begin resets sequence and builds stable idempotency keys`() {
        val cursor = CallSignalingOutboundCursor()
        cursor.begin(epochSeed = 42L)
        val first = cursor.next("call-a", "u1", "OFFER")
        val second = cursor.next("call-a", "u1", "ice-candidate")
        assertEquals(42L, first.epoch)
        assertEquals(1L, first.sequence)
        assertEquals("call-a|u1|42|1|offer", first.idempotencyKey)
        assertEquals(42L, second.epoch)
        assertEquals(2L, second.sequence)
        assertEquals("call-a|u1|42|2|ice-candidate", second.idempotencyKey)
    }

    @Test
    fun `sequence is allocated independently per call target pair`() {
        val cursor = CallSignalingOutboundCursor()
        cursor.begin(epochSeed = 7L)

        val toAlice = cursor.next("call-a", "u2", "offer")
        val toBob = cursor.next("call-a", "u3", "offer")
        val toAliceAgain = cursor.next("call-a", "u2", "ice-candidate")
        val nextCall = cursor.next("call-b", "u2", "offer")

        assertEquals(1L, toAlice.sequence)
        assertEquals(1L, toBob.sequence, "群呼其他成员必须从 1 开始")
        assertEquals(2L, toAliceAgain.sequence, "同一目标继续单调递增")
        assertEquals(1L, nextCall.sequence, "新 callId 重新计数")
        assertEquals(7L, toAlice.epoch)
        assertEquals(7L, toBob.epoch)
        assertEquals("call-a|u2|7|1|offer", toAlice.idempotencyKey)
        assertEquals("call-a|u3|7|1|offer", toBob.idempotencyKey)
        assertEquals("call-a|u2|7|2|ice-candidate", toAliceAgain.idempotencyKey)
    }

    @Test
    fun `begin clears per-target sequences while keeping epoch`() {
        val cursor = CallSignalingOutboundCursor()
        cursor.next("call-a", "u2", "offer")
        cursor.next("call-a", "u2", "ice-candidate")
        cursor.next("call-a", "u3", "offer")

        cursor.begin(epochSeed = 99L)

        assertEquals(99L, cursor.currentEpoch())
        assertEquals(1L, cursor.next("call-a", "u2", "offer").sequence)
        assertEquals(1L, cursor.next("call-a", "u3", "offer").sequence)
    }
}
