package com.maodouchat.domain.conversation

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// PushTransportController 的 fuzz：会话缺失/空白/已连通/未连通随机组合，
// 状态与拨号次数都对照手写 oracle；零生产改动。
class PushTransportControllerFuzzTest {

    private val url = "wss://example.test/ws"

    private fun oracle(session: Pair<String, String>?, connected: Boolean): Pair<PushTransportState, Boolean> {
        if (session == null) return PushTransportState.NoSession to false
        val (owner, token) = session
        if (owner.isBlank() || token.isBlank()) return PushTransportState.NoSession to false
        if (connected) return PushTransportState.Connected(owner) to false
        return PushTransportState.Connecting(owner) to true
    }

    private fun controller(
        session: Pair<String, String>?,
        connected: Boolean,
        dials: MutableList<Pair<String, String>>,
    ) = PushTransportController(
        session = { session },
        isConnected = { connected },
        socket = PushSocketPort { u, t -> dials += u to t },
        url = url,
    )

    @Test
    fun `random sessions match oracle`() {
        val random = Random(239101)
        val owners = listOf("owner", "u-9", " ", "", "alice")
        val tokens = listOf("token", "t-1", " ", "", "xyz")
        repeat(300) {
            val session = when (random.nextInt(5)) {
                0 -> null
                1 -> owners.random(random) to tokens.random(random)
                2 -> "" to tokens.random(random)
                3 -> owners.random(random) to ""
                else -> owners.random(random) to tokens.random(random)
            }
            val connected = random.nextBoolean()
            val dials = mutableListOf<Pair<String, String>>()
            val (expectedState, shouldDial) = oracle(session, connected)
            assertEquals(expectedState, controller(session, connected, dials).ensureForegroundConnection())
            assertEquals(shouldDial, dials.isNotEmpty())
            if (shouldDial) assertEquals(listOf(url to session!!.second), dials)
        }
    }

    @Test
    fun `blank owner or token never dials`() {
        val sessions: List<Pair<String, String>?> = listOf(
            null,
            "" to "tok",
            "owner" to "",
            "" to "",
            "   " to "tok",
            "owner" to "  ",
        )
        for (session in sessions) {
            val dials = mutableListOf<Pair<String, String>>()
            assertEquals(PushTransportState.NoSession, controller(session, connected = false, dials).ensureForegroundConnection())
            assertEquals(emptyList(), dials)
            // 已连通也不改变结论：空白检查先于连通检查。
            assertEquals(PushTransportState.NoSession, controller(session, connected = true, dials).ensureForegroundConnection())
            assertEquals(emptyList(), dials)
        }
    }

    @Test
    fun `connected session short circuits without dialing`() {
        val dials = mutableListOf<Pair<String, String>>()
        val transport = controller("owner" to "token", connected = true, dials)
        assertEquals(PushTransportState.Connected("owner"), transport.ensureForegroundConnection())
        assertEquals(emptyList(), dials)
    }

    @Test
    fun `onNetworkAvailable delegates to ensure and stop is a no-op`() {
        val dials = mutableListOf<Pair<String, String>>()
        val transport = controller("owner" to "token", connected = false, dials)
        assertEquals(PushTransportState.Connecting("owner"), transport.onNetworkAvailable())
        assertEquals(listOf(url to "token"), dials)
        // 每次调用都重新拨号，不缓存上一次的状态。
        assertEquals(PushTransportState.Connecting("owner"), transport.onNetworkAvailable())
        assertEquals(2, dials.size)
        transport.stop()
        assertEquals(PushTransportState.Connecting("owner"), transport.ensureForegroundConnection())
        assertEquals(3, dials.size)

        val idle = controller(null, connected = false, mutableListOf())
        assertEquals(PushTransportState.NoSession, idle.onNetworkAvailable())
        idle.stop()
    }
}
