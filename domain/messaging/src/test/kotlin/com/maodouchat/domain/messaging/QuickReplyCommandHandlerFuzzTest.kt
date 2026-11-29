package com.maodouchat.domain.messaging

import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// fuzz 第二百二十七块：QuickReplyCommandHandler 的判定表。门禁、去重、
// 发送三端口全是注入的，测的是“先判空、再门禁、去重挡、发失败不记”这条链。

private class FakeGate227(private val verdicts: ArrayDeque<ChatGateVerdict>) : QuickReplyGatePort {
    val calls = mutableListOf<QuickReplyCommand>()
    override suspend fun check(command: QuickReplyCommand): ChatGateVerdict {
        calls += command
        return verdicts.removeFirst()
    }
}

private class FakeDedupe227 : QuickReplyDedupePort {
    val remembered = mutableSetOf<QuickReplyCommand>()
    override fun isDuplicate(command: QuickReplyCommand): Boolean = command in remembered
    override fun remember(command: QuickReplyCommand) {
        remembered += command
    }
}

private class FakeSender227(private val outcomes: ArrayDeque<Boolean>) : QuickReplySendPort {
    val calls = mutableListOf<QuickReplyCommand>()
    override suspend fun send(command: QuickReplyCommand): Boolean {
        calls += command
        return outcomes.removeFirst()
    }
}

private fun expectedVerdict227(
    command: QuickReplyCommand,
    gate: ChatGateVerdict,
    duplicate: Boolean,
    sent: Boolean,
): QuickReplyCommandResult = when {
    command.ownerUserId.isBlank() || command.chatId.isBlank() || command.text.isBlank() ->
        QuickReplyCommandResult.Rejected("invalid_command")
    gate is ChatGateVerdict.Rejected -> QuickReplyCommandResult.Rejected(gate.reason)
    duplicate -> QuickReplyCommandResult.Duplicate
    !sent -> QuickReplyCommandResult.Failed
    else -> QuickReplyCommandResult.Sent
}

class QuickReplyCommandHandlerFuzzTest {

    private val fieldPool227 = listOf(
        "", " ", "  \t ", "u1", "u2", "owner", "chat-1", "c",
        "hello", "hi \uD83D\uDC4B", "x".repeat(50),
    )
    private val reasonPool227 = listOf("blocked", "muted", "rate_limited", "")

    @Test
    fun randomCases() = runTest {
        val r = Random(227101)
        repeat(300) { i ->
            val command = QuickReplyCommand(
                ownerUserId = fieldPool227.random(r),
                chatId = fieldPool227.random(r),
                text = fieldPool227.random(r),
            )
            val gateVerdict = if (r.nextBoolean()) ChatGateVerdict.Allowed
            else ChatGateVerdict.Rejected(reasonPool227.random(r))
            val sent = r.nextBoolean()
            val gate = FakeGate227(ArrayDeque(listOf(gateVerdict)))
            val dedupe = FakeDedupe227()
            val preRemembered = r.nextInt(4) == 0
            if (preRemembered) dedupe.remember(command)
            val sender = FakeSender227(ArrayDeque(listOf(sent)))
            val handler = QuickReplyCommandHandler(gate, dedupe, sender)

            val got = handler.execute(command)
            val want = expectedVerdict227(command, gateVerdict, preRemembered, sent)
            assertEquals(want, got, "case=$i command=$command gate=$gateVerdict dup=$preRemembered sent=$sent")
            val invalid = command.ownerUserId.isBlank() || command.chatId.isBlank() || command.text.isBlank()
            // 无效命令根本不到门禁；门禁拒绝/重复时不调发送；只有发成功才记去重。
            assertEquals(if (invalid) 0 else 1, gate.calls.size, "case=$i gate calls")
            val expectSend = !invalid && gateVerdict is ChatGateVerdict.Allowed && !preRemembered
            assertEquals(if (expectSend) 1 else 0, sender.calls.size, "case=$i sender calls")
            // 预先记下的去重项一直在；只有发成功才会新记一条。
            assertEquals(preRemembered || want is QuickReplyCommandResult.Sent, command in dedupe.remembered, "case=$i remembered")
        }
    }

    @Test
    fun boundaryCases() = runTest {
        val blankPool = listOf("", " ", "\t", "\n", "   \t  ")
        var i = 0
        for (blank in blankPool) {
            for ((owner, chat, text) in listOf(
                Triple(blank, "c1", "hi"),
                Triple("u1", blank, "hi"),
                Triple("u1", "c1", blank),
            )) {
                val command = QuickReplyCommand(owner, chat, text)
                val gate = FakeGate227(ArrayDeque(listOf(ChatGateVerdict.Allowed)))
                val dedupe = FakeDedupe227()
                val sender = FakeSender227(ArrayDeque(listOf(true)))
                val got = QuickReplyCommandHandler(gate, dedupe, sender).execute(command)
                assertEquals(QuickReplyCommandResult.Rejected("invalid_command"), got, "blank case=$i")
                assertTrue(gate.calls.isEmpty() && sender.calls.isEmpty(), "blank case=$i no side effects")
                assertTrue(dedupe.remembered.isEmpty(), "blank case=$i nothing remembered")
                i++
            }
        }
        // 门禁拒绝理由原样透传，包括空理由。
        for (reason in reasonPool227) {
            val command = QuickReplyCommand("u1", "c1", "hi")
            val gate = FakeGate227(ArrayDeque(listOf(ChatGateVerdict.Rejected(reason))))
            val sender = FakeSender227(ArrayDeque(listOf(true)))
            val got = QuickReplyCommandHandler(gate, FakeDedupe227(), sender).execute(command)
            assertEquals(QuickReplyCommandResult.Rejected(reason), got, "reason=<$reason>")
            assertTrue(sender.calls.isEmpty(), "rejected reason=<$reason> never sends")
        }
    }

    @Test
    fun pinnedCases() = runTest {
        val command = QuickReplyCommand("u1", "c1", "hi")
        // 门禁 × 去重 × 发送的 8 种组合全矩阵。
        for (allowed in listOf(true, false)) {
            for (duplicate in listOf(true, false)) {
                for (sent in listOf(true, false)) {
                    val gateVerdict = if (allowed) ChatGateVerdict.Allowed
                    else ChatGateVerdict.Rejected("nope")
                    val gate = FakeGate227(ArrayDeque(listOf(gateVerdict)))
                    val dedupe = FakeDedupe227()
                    if (duplicate) dedupe.remember(command)
                    val sender = FakeSender227(ArrayDeque(listOf(sent)))
                    val got = QuickReplyCommandHandler(gate, dedupe, sender).execute(command)
                    assertEquals(
                        expectedVerdict227(command, gateVerdict, duplicate, sent),
                        got,
                        "matrix allowed=$allowed dup=$duplicate sent=$sent",
                    )
                }
            }
        }
        assertEquals(
            QuickReplyCommandResult.Rejected("invalid_command"),
            QuickReplyCommandHandler(
                FakeGate227(ArrayDeque(listOf(ChatGateVerdict.Allowed))),
                FakeDedupe227(),
                FakeSender227(ArrayDeque(listOf(true))),
            ).execute(QuickReplyCommand("", "c1", "hi")),
            "empty owner is invalid",
        )
    }

    @Test
    fun failedSendIsNotRememberedSoRetrySendsAgain() = runTest {
        val command = QuickReplyCommand("u1", "c1", "hi")
        val gate = FakeGate227(ArrayDeque(List(3) { ChatGateVerdict.Allowed }))
        val dedupe = FakeDedupe227()
        val sender = FakeSender227(ArrayDeque(listOf(false, false, true)))
        val handler = QuickReplyCommandHandler(gate, dedupe, sender)
        // 两次发送失败都不记去重，第三次才发成功并记下；第四次直接判重复。
        assertEquals(QuickReplyCommandResult.Failed, handler.execute(command))
        assertEquals(QuickReplyCommandResult.Failed, handler.execute(command))
        assertFalse(command in dedupe.remembered, "failed sends must not be remembered")
        assertEquals(QuickReplyCommandResult.Sent, handler.execute(command))
        assertTrue(command in dedupe.remembered, "successful send is remembered")
        val gate2 = FakeGate227(ArrayDeque(listOf(ChatGateVerdict.Allowed)))
        val sender2 = FakeSender227(ArrayDeque(listOf(true)))
        assertEquals(
            QuickReplyCommandResult.Duplicate,
            QuickReplyCommandHandler(gate2, dedupe, sender2).execute(command),
            "remembered command is duplicate",
        )
        assertTrue(sender2.calls.isEmpty(), "duplicate never reaches sender")
    }
}
