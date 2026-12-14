package com.maodouchat.domain.calls

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P1-CALL-01：出站信令按 (callId, toUserId) 独立分配序号，同一目标串行发送，不同目标并行。
 */
class CallSignalingSenderOrderingTest {

    private class GatedGateway : CallSignalingGateway {
        data class WsCall(val toUserId: String, val type: String, val epoch: Long, val sequence: Long)
        data class RestCall(val toUserId: String, val type: String, val epoch: Long, val sequence: Long)

        val events = mutableListOf<String>()
        val wsCalls = mutableListOf<WsCall>()
        val restCalls = mutableListOf<RestCall>()
        val gatedOffers = mutableMapOf<String, CompletableDeferred<Unit>>()

        fun gateOffer(toUserId: String): CompletableDeferred<Unit> =
            CompletableDeferred<Unit>().also { gatedOffers[toUserId] = it }

        override fun sendViaWebSocket(
            toUserId: String,
            type: String,
            payload: String,
            callId: String,
            groupId: String,
            groupMemberIds: List<String>,
            groupInvite: Boolean,
            epoch: Long,
            sequence: Long,
            idempotencyKey: String,
        ): Boolean {
            events += "ws:$toUserId:$type:$sequence"
            wsCalls += WsCall(toUserId, type, epoch, sequence)
            return true
        }

        override suspend fun sendViaRest(
            token: String,
            toUserId: String,
            type: String,
            payload: String,
            callId: String,
            groupId: String,
            groupMemberIds: List<String>,
            groupInvite: Boolean,
            epoch: Long,
            sequence: Long,
            idempotencyKey: String,
        ): Result<Unit> {
            restCalls += RestCall(toUserId, type, epoch, sequence)
            events += "rest-start:$toUserId:$type:$sequence"
            gatedOffers[toUserId]?.let { gate ->
                gate.await()
                gatedOffers.remove(toUserId)
            }
            events += "rest-end:$toUserId:$type:$sequence"
            return Result.success(Unit)
        }
    }

    private class Fixture {
        val gateway = GatedGateway()
        val gate = CallSessionGate()
        val session = gate.begin()
        var state = CallUiState(callState = CallState.CONNECTED)

        fun sender(scope: kotlinx.coroutines.CoroutineScope) = CallSignalingSender(
            scope = scope,
            token = { "tok" },
            activeCallId = { "call-1" },
            activeGroupId = { "" },
            meshGroupMemberIds = { emptyList() },
            activeCallSession = { session },
            callSessionGate = gate,
            outboundSignalingCursor = CallSignalingOutboundCursor(),
            gateway = gateway,
            updateState = { transform -> state = transform(state) },
            text = { message, args -> "${message.name}(${args.joinToString(",")})" },
            failureReason = { it.message ?: "?" },
            onEndCall = {},
        )
    }

    @Test
    fun `same target ICE waits for the in-flight REST offer before sending`() = runTest {
        val f = Fixture()
        val sender = f.sender(this)
        val offerGate = f.gateway.gateOffer("uA")

        sender.sendSdp("uA", "offer", "v=0-sdp")
        runCurrent()
        sender.sendIceCandidate("uA", "0", 0, "candidate")

        // RED：旧实现每条信令各自 launch，ICE 会在 offer 的 REST 响应前发出并被服务端水位判旧。
        assertEquals(listOf("ws:uA:offer:1", "rest-start:uA:offer:1"), f.gateway.events)

        offerGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            listOf(
                "ws:uA:offer:1",
                "rest-start:uA:offer:1",
                "rest-end:uA:offer:1",
                "ws:uA:ice-candidate:2",
            ),
            f.gateway.events,
        )
        val offer = f.gateway.wsCalls.first { it.type == "offer" }
        val ice = f.gateway.wsCalls.single { it.type == "ice-candidate" }
        assertTrue(ice.sequence > offer.sequence, "同目标后发 ICE 必须拿到更大的序号：offer=$offer ice=$ice")
        assertTrue(f.gateway.restCalls.none { it.type == "ice-candidate" }, "WS 成功的 ICE 不应补 REST")
    }

    @Test
    fun `different targets send in parallel with independent sequences`() = runTest {
        val f = Fixture()
        val sender = f.sender(this)
        f.gateway.gateOffer("uA")

        sender.sendSdp("uA", "offer", "offer-a")
        runCurrent()
        sender.sendSdp("uB", "offer", "offer-b")
        runCurrent()

        // RED：旧实现共享游标，uB 会拿到 seq=2；且 uA 被阻塞时 uB 仍应立即完成。
        val aOffer = f.gateway.wsCalls.single { it.toUserId == "uA" && it.type == "offer" }
        val bOffer = f.gateway.wsCalls.single { it.toUserId == "uB" && it.type == "offer" }
        assertEquals(1L, aOffer.sequence)
        assertEquals(1L, bOffer.sequence, "不同目标必须各自从 1 开始编号")
        assertEquals(aOffer.epoch, bOffer.epoch)
        assertTrue(
            f.gateway.events.contains("rest-end:uB:offer:1"),
            "uA 的 REST 阻塞不得串行化 uB：${f.gateway.events}",
        )
        assertTrue(f.gateway.events.none { it == "rest-end:uA:offer:1" }, "uA 仍应处于阻塞中")

        f.gateway.gatedOffers.getValue("uA").complete(Unit)
        advanceUntilIdle()
        assertTrue(f.gateway.events.contains("rest-end:uA:offer:1"))
    }
}
