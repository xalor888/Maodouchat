package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

// UTF-16 码元 hex 编码：串里出现分隔符也不怕。
private fun encStr214c(s: String): String {
    val out = StringBuilder()
    for (ch in s) out.append("%04x".format(ch.code))
    return out.toString()
}

private fun bit214c(b: Boolean): String = if (b) "1" else "0"

private fun optLong214c(v: Long?): String = v?.toString() ?: "~"

// 抛错种：0 正常，1 IllegalStateException，2 CancellationException。
private data class OutCase214c(
    val resolveKind: Int = 0,
    val durableKind: Int = 0,
    val commitThrows: Boolean = false,
    val afterKind: Int = 0,
    val sessionCurrent: Boolean = true,
    val failureThrows: Boolean = false,
    val persistThrows: Boolean = false,
    val ctxId: String = "chat-1",
    val groupRevision: Long? = 3L,
    val optimisticChatId: String = "c0",
    val useRetry: Boolean = false,
)

private fun outOracle214c(c: OutCase214c): String {
    val effects = mutableListOf<String>()
    var durable = Message(id = "m1", chatId = c.optimisticChatId, senderId = "alice", content = "hi")
    var committed = false
    fun failed(errorMsg: String): String {
        val failed = durable.copy(status = MessageStatus.FAILED)
        if (failed.chatId.isNotBlank()) {
            effects += "PERSIST:" + encStr214c(failed.chatId)
        }
        return "F:${encStr214c(failed.id)}:${encStr214c(failed.chatId)}:${failed.status}:${encStr214c(errorMsg)}:${bit214c(committed)}"
    }
    fun failureCallback() {
        // retry 走默认空回调，不留痕迹。
        if (!c.useRetry) effects += "FAILURE"
    }
    // 解析。
    effects += "RESOLVE"
    if (c.resolveKind != 0) {
        val msg = if (c.resolveKind == 1) "resolve boom" else "resolve cancelled"
        if (c.resolveKind == 2) {
            failureCallback()
            return "T:${encStr214c(msg)};E:" + effects.joinToString(",")
        }
        failureCallback()
        return failed(msg) + ";E:" + effects.joinToString(",")
    }
    // 绑定到解析出的会话，再落盘。
    durable = durable.copy(chatId = c.ctxId)
    effects += if (c.useRetry) "RETRY" else "STAGE"
    if (c.durableKind != 0) {
        val msg = if (c.durableKind == 1) "durable boom" else "durable cancelled"
        if (c.durableKind == 2) {
            failureCallback()
            return "T:${encStr214c(msg)};E:" + effects.joinToString(",")
        }
        failureCallback()
        return failed(msg) + ";E:" + effects.joinToString(",")
    }
    committed = true
    if (!c.useRetry) {
        effects += "COMMIT"
        // onDurableCommit 的抛错只记 convergence warning，不影响后续。
    }
    // 换号判断早于 afterDurableCommit：旧账号的 bot inbox 转发不能执行。
    if (!c.sessionCurrent) {
        return "T:${encStr214c("outgoing_message_session_changed")};E:" + effects.joinToString(",")
    }
    if (!c.useRetry) {
        effects += "AFTER"
        if (c.afterKind != 0) {
            val msg = if (c.afterKind == 1) "after boom" else "after cancelled"
            if (c.afterKind == 2) {
                return "T:${encStr214c(msg)};E:" + effects.joinToString(",")
            }
            // 提交后副作用异常只记 convergence warning，不再把消息改成 FAILED。
        }
    }
    return "S:${encStr214c(durable.id)}:${encStr214c(durable.chatId)}:${encStr214c(c.ctxId)}:${optLong214c(c.groupRevision)};E:" +
        effects.joinToString(",")
}

private suspend fun outProd214c(c: OutCase214c): String {
    val effects = mutableListOf<String>()
    val optimistic = Message(id = "m1", chatId = c.optimisticChatId, senderId = "alice", content = "hi")
    val command = OutgoingMessageCommand(
        ownerUserId = "alice",
        optimisticMessage = optimistic,
        body = "wire body",
        type = MessageType.TEXT,
    )
    val coordinator = OutgoingMessageCoordinator(
        resolveConversation = {
            effects += "RESOLVE"
            when (c.resolveKind) {
                1 -> throw IllegalStateException("resolve boom")
                2 -> throw CancellationException("resolve cancelled")
                else -> OutgoingConversationContext(c.ctxId, c.groupRevision, isGroup = true, peerUserId = null)
            }
        },
        stageDurableMessage = { _, _, _, _ ->
            effects += "STAGE"
            when (c.durableKind) {
                1 -> throw IllegalStateException("durable boom")
                2 -> throw CancellationException("durable cancelled")
            }
        },
        retryDurableMessage = { _, _, _, _ ->
            effects += "RETRY"
            when (c.durableKind) {
                1 -> throw IllegalStateException("durable boom")
                2 -> throw CancellationException("durable cancelled")
            }
        },
        persistFailedMessage = { message ->
            effects += "PERSIST:" + encStr214c(message.chatId)
            if (c.persistThrows) throw IllegalStateException("persist boom")
        },
        isOwnerSessionCurrent = { c.sessionCurrent },
    )
    fun encodeResult(result: OutgoingMessageResult): String = when (result) {
        is OutgoingMessageResult.Staged -> "S:${encStr214c(result.message.id)}:${encStr214c(result.message.chatId)}:" +
            "${encStr214c(result.conversation.conversationId)}:${optLong214c(result.conversation.groupRevision)}"
        is OutgoingMessageResult.Failed -> "F:${encStr214c(result.message.id)}:${encStr214c(result.message.chatId)}:" +
            "${result.message.status}:${encStr214c(result.error.message ?: "?")}:${bit214c(result.durableCommitCompleted)}"
    }
    return try {
        val result = if (c.useRetry) {
            coordinator.retry(command)
        } else {
            coordinator.enqueue(
                command,
                onDurableCommit = {
                    effects += "COMMIT"
                    if (c.commitThrows) throw IllegalStateException("commit boom")
                },
                onDurableFailure = {
                    effects += "FAILURE"
                    if (c.failureThrows) throw IllegalStateException("failure boom")
                },
                afterDurableCommit = { _, _ ->
                    effects += "AFTER"
                    when (c.afterKind) {
                        1 -> throw IllegalStateException("after boom")
                        2 -> throw CancellationException("after cancelled")
                    }
                },
            )
        }
        encodeResult(result) + ";E:" + effects.joinToString(",")
    } catch (cancelled: CancellationException) {
        "T:${encStr214c(cancelled.message ?: "?")};E:" + effects.joinToString(",")
    }
}

private val OUT_CTX_IDS214c = listOf("", "chat-1", "chat-2")
private val OUT_OPT_CHAT_IDS214c = listOf("", "c0", "c1")
private val OUT_REVISIONS214c = listOf<Long?>(null, 0L, 3L)

private fun randomOutCase214c(r: Random): OutCase214c = OutCase214c(
    resolveKind = if (r.nextInt(6) == 0) r.nextInt(1, 3) else 0,
    durableKind = if (r.nextInt(6) == 0) r.nextInt(1, 3) else 0,
    commitThrows = r.nextInt(6) == 0,
    afterKind = if (r.nextInt(6) == 0) r.nextInt(1, 3) else 0,
    sessionCurrent = r.nextInt(6) != 0,
    failureThrows = r.nextInt(6) == 0,
    persistThrows = r.nextInt(6) == 0,
    ctxId = OUT_CTX_IDS214c[r.nextInt(OUT_CTX_IDS214c.size)],
    groupRevision = OUT_REVISIONS214c[r.nextInt(OUT_REVISIONS214c.size)],
    optimisticChatId = OUT_OPT_CHAT_IDS214c[r.nextInt(OUT_OPT_CHAT_IDS214c.size)],
    useRetry = r.nextBoolean(),
)

private fun boundaryOutCase214c(r: Random): OutCase214c {
    val base = OutCase214c()
    return when (r.nextInt(24)) {
        0 -> base.copy(resolveKind = 1)
        1 -> base.copy(resolveKind = 2)
        2 -> base.copy(durableKind = 1)
        3 -> base.copy(durableKind = 2)
        4 -> base.copy(commitThrows = true)
        5 -> base.copy(afterKind = 1)
        6 -> base.copy(afterKind = 2)
        7 -> base.copy(sessionCurrent = false)
        8 -> base.copy(failureThrows = true, durableKind = 1)
        9 -> base.copy(failureThrows = true, resolveKind = 1)
        10 -> base.copy(persistThrows = true, durableKind = 1)
        11 -> base.copy(persistThrows = true, resolveKind = 1)
        12 -> base.copy(ctxId = "")
        13 -> base.copy(ctxId = "", durableKind = 1)
        14 -> base.copy(optimisticChatId = "", resolveKind = 1)
        15 -> base.copy(groupRevision = null)
        16 -> base.copy(useRetry = true)
        17 -> base.copy(useRetry = true, durableKind = 1)
        18 -> base.copy(useRetry = true, durableKind = 2)
        19 -> base.copy(useRetry = true, resolveKind = 2)
        20 -> base.copy(useRetry = true, sessionCurrent = false)
        21 -> base.copy(useRetry = true, commitThrows = true, afterKind = 1)
        22 -> base.copy(durableKind = 1, afterKind = 1, sessionCurrent = false)
        else -> base.copy(resolveKind = 1, durableKind = 1, afterKind = 1, sessionCurrent = false)
    }
}

// ---------- tests ----------

class OutgoingMessageCoordinatorFuzzTest {

    @Test
    fun randomCases() = runTest {
        val r = Random(214301)
        repeat(300) {
            val c = randomOutCase214c(r)
            assertEquals(outOracle214c(c), outProd214c(c))
        }
    }

    @Test
    fun boundaryCases() = runTest {
        val r = Random(214302)
        repeat(200) {
            val c = boundaryOutCase214c(r)
            assertEquals(outOracle214c(c), outProd214c(c))
        }
    }

    @Test
    fun pinnedCases() = runTest {
        val cases = listOf(
            OutCase214c(),
            OutCase214c(useRetry = true),
            OutCase214c(resolveKind = 1),
            OutCase214c(resolveKind = 2),
            OutCase214c(resolveKind = 1, optimisticChatId = ""),
            OutCase214c(durableKind = 1),
            OutCase214c(durableKind = 2),
            OutCase214c(durableKind = 1, ctxId = ""),
            OutCase214c(commitThrows = true),
            OutCase214c(commitThrows = true, afterKind = 1),
            OutCase214c(afterKind = 1),
            OutCase214c(afterKind = 2),
            OutCase214c(afterKind = 1, sessionCurrent = false),
            OutCase214c(sessionCurrent = false),
            OutCase214c(sessionCurrent = false, useRetry = true),
            OutCase214c(durableKind = 1, failureThrows = true, persistThrows = true),
            OutCase214c(resolveKind = 2, failureThrows = true),
            OutCase214c(useRetry = true, durableKind = 2),
            OutCase214c(useRetry = true, resolveKind = 1, optimisticChatId = ""),
            OutCase214c(groupRevision = null, ctxId = "chat-2"),
        )
        for (c in cases) {
            assertEquals(outOracle214c(c), outProd214c(c))
        }
    }
}
