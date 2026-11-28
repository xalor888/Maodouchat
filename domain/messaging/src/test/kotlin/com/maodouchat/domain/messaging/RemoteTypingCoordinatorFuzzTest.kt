package com.maodouchat.domain.messaging

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

private fun encStr213c(s: String): String {
    val out = StringBuilder()
    for (ch in s) out.append("%04x".format(ch.code))
    return out.toString()
}

private fun opt213c(s: String?): String = s?.let { encStr213c(it) } ?: "~"

// op kind：0 event，1 advance，2 clear。
private data class TypOp213c(
    val kind: Int,
    val activeChat: String = "ch1",
    val eventChat: String = "ch1",
    val userId: String = "u1",
    val isTyping: Boolean = true,
    val advanceMs: Long = 0L,
)

private data class TypCase213c(
    val timeoutMs: Long = 3000L,
    val ops: List<TypOp213c> = emptyList(),
)

private data class TypLease213c(
    val generation: Long,
    val deadline: Long,
    val seq: Long,
)

private fun typOracle213c(c: TypCase213c): String {
    val effects = mutableListOf<String>()
    var now = 0L
    var generation = 0L
    var seq = 0L
    val active = linkedMapOf<String, TypLease213c>()
    var lastCb: String? = null
    var hasCb = false
    fun emit(user: String?) {
        lastCb = user
        hasCb = true
        effects += "CB:" + opt213c(user)
    }
    fun renew(userId: String) {
        generation += 1
        active.remove(userId)
        active[userId] = TypLease213c(generation, now + c.timeoutMs, seq++)
        emit(userId)
    }
    fun stop(userId: String) {
        if (active.remove(userId) == null) return
        emit(active.keys.lastOrNull())
    }
    fun expireDue() {
        while (true) {
            val next = active.entries
                .filter { it.value.deadline <= now }
                .minWithOrNull(compareBy({ it.value.deadline }, { it.value.seq }))
                ?: break
            active.remove(next.key)
            emit(active.keys.lastOrNull())
        }
    }
    for (op in c.ops) {
        when (op.kind) {
            0 -> {
                if (shouldApplyTypingEvent(op.activeChat, op.eventChat) && !op.userId.isBlank()) {
                    if (op.isTyping) renew(op.userId) else stop(op.userId)
                }
            }
            1 -> {
                now += op.advanceMs
                expireDue()
            }
            else -> {
                val had = active.isNotEmpty()
                active.clear()
                if (had) emit(null)
            }
        }
        effects += "FIN:" + if (hasCb) opt213c(lastCb) else "?"
    }
    return effects.joinToString(",")
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun typProd213c(c: TypCase213c): String {
    val effects = mutableListOf<String>()
    var lastCb: String? = null
    var hasCb = false
    val testScope = TestScope()
    val coordinator = RemoteTypingCoordinator(
        scope = testScope,
        timeoutMs = c.timeoutMs,
        onTypingUserChanged = { user ->
            lastCb = user
            hasCb = true
            effects += "CB:" + opt213c(user)
        },
    )
    for (op in c.ops) {
        when (op.kind) {
            0 -> coordinator.onEvent(op.activeChat, op.eventChat, op.userId, op.isTyping)
            1 -> testScope.advanceTimeBy(op.advanceMs)
            else -> coordinator.clear()
        }
        testScope.runCurrent()
        effects += "FIN:" + if (hasCb) opt213c(lastCb) else "?"
    }
    testScope.cancel()
    return effects.joinToString(",")
}

private val TYP_USERS213c = listOf("u1", "u2", "u3", "", " ", "\u00A0", "\u2000", "u1")
private val TYP_CHATS213c = listOf("ch1", "ch2", "", " ")

private fun randomTypOp213c(r: Random): TypOp213c {
    val kind = r.nextInt(10)
    return when {
        kind < 6 -> TypOp213c(
            kind = 0,
            activeChat = TYP_CHATS213c[r.nextInt(TYP_CHATS213c.size)],
            eventChat = TYP_CHATS213c[r.nextInt(TYP_CHATS213c.size)],
            userId = TYP_USERS213c[r.nextInt(TYP_USERS213c.size)],
            isTyping = r.nextBoolean(),
        )
        kind < 9 -> TypOp213c(kind = 1, advanceMs = listOf(0L, 50L, 100L, 1000L, 3000L, 5000L)[r.nextInt(6)])
        else -> TypOp213c(kind = 2)
    }
}

private fun randomTypCase213c(r: Random): TypCase213c = TypCase213c(
    timeoutMs = listOf(100L, 1000L, 3000L)[r.nextInt(3)],
    ops = List(r.nextInt(0, 11)) { randomTypOp213c(r) },
)

private fun boundaryTypCase213c(r: Random): TypCase213c {
    val base = TypCase213c(timeoutMs = 3000L)
    return when (r.nextInt(28)) {
        0 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1")))
        1 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2")))
        2 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2"), TypOp213c(0, userId = "u2", isTyping = false)))
        3 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2"), TypOp213c(0, userId = "u1", isTyping = false)))
        4 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u9", isTyping = false)))
        5 -> base.copy(ops = listOf(TypOp213c(0, activeChat = "ch1", eventChat = "ch2", userId = "u1")))
        6 -> base.copy(ops = listOf(TypOp213c(0, activeChat = "", eventChat = "", userId = "u1")))
        7 -> base.copy(ops = listOf(TypOp213c(0, activeChat = " ", eventChat = " ", userId = "u1")))
        8 -> base.copy(ops = listOf(TypOp213c(0, userId = "")))
        9 -> base.copy(ops = listOf(TypOp213c(0, userId = " ")))
        10 -> base.copy(ops = listOf(TypOp213c(0, userId = "\u00A0")))
        11 -> base.copy(ops = listOf(TypOp213c(0, userId = "\u2000")))
        12 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 2999L)))
        13 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 3000L)))
        14 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 3001L)))
        15 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2"), TypOp213c(1, advanceMs = 3000L)))
        16 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 2000L), TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 1100L)))
        17 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 2000L), TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 1900L)))
        18 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 3000L)))
        19 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(2)))
        20 -> base.copy(ops = listOf(TypOp213c(2)))
        21 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(2), TypOp213c(1, advanceMs = 5000L)))
        22 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 3000L), TypOp213c(0, userId = "u1")))
        23 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2"), TypOp213c(0, userId = "u3"), TypOp213c(0, userId = "u2", isTyping = false), TypOp213c(1, advanceMs = 3000L)))
        24 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 0L)))
        25 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1")), timeoutMs = 100L)
        26 -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 99L), TypOp213c(1, advanceMs = 1L)), timeoutMs = 100L)
        else -> base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2"), TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 3000L)))
    }
}

// ---------- tests ----------

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteTypingCoordinatorFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(213301)
        repeat(300) {
            val c = randomTypCase213c(r)
            assertEquals(typOracle213c(c), typProd213c(c))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(213302)
        repeat(200) {
            val c = boundaryTypCase213c(r)
            assertEquals(typOracle213c(c), typProd213c(c))
        }
    }

    @Test
    fun pinnedCases() {
        val base = TypCase213c(timeoutMs = 3000L)
        val cases = listOf(
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2"))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2"), TypOp213c(0, userId = "u2", isTyping = false))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2"), TypOp213c(0, userId = "u1", isTyping = false))),
            base.copy(ops = listOf(TypOp213c(0, activeChat = "ch1", eventChat = "ch2", userId = "u1"))),
            base.copy(ops = listOf(TypOp213c(0, userId = ""))),
            base.copy(ops = listOf(TypOp213c(0, userId = "\u00A0"))),
            base.copy(ops = listOf(TypOp213c(0, userId = "\u2000"))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 2999L))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 3000L))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 3000L), TypOp213c(0, userId = "u1"))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 2000L), TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 1900L))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(2))),
            base.copy(ops = listOf(TypOp213c(2))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(2), TypOp213c(1, advanceMs = 5000L))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u2"), TypOp213c(0, userId = "u3"), TypOp213c(0, userId = "u2", isTyping = false), TypOp213c(1, advanceMs = 3000L))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 3000L))),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1")), timeoutMs = 100L),
            base.copy(ops = listOf(TypOp213c(0, userId = "u1"), TypOp213c(1, advanceMs = 99L), TypOp213c(1, advanceMs = 1L)), timeoutMs = 100L),
            base.copy(ops = emptyList()),
        )
        for (c in cases) {
            assertEquals(typOracle213c(c), typProd213c(c))
        }
    }
}
