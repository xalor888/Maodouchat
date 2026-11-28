package com.maodouchat.domain.groups

import com.maodouchat.core.model.SenderKeyDistributionStatusDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

// ---------- oracle ----------

// UTF-16 码元 hex 编码：串里出现分隔符也不怕。
private fun encStr212c(s: String): String {
    val out = StringBuilder()
    for (ch in s) out.append("%04x".format(ch.code))
    return out.toString()
}

private fun bit212c(b: Boolean): String = if (b) "1" else "0"

private fun statusEnc212c(s: SenderKeyDistributionStatusDto): String = listOf(
    encStr212c(s.chatId),
    s.epoch.toString(),
    s.total.toString(),
    s.sent.toString(),
    s.failed.toString(),
    s.pending.toString(),
).joinToString(":")

// op kind：0 runAutomatic，1 runManual，2 setLocal，3 coverageComplete 直查。
private data class GskOp212c(
    val kind: Int,
    val chatId: String = "chat-1",
    val epoch: Long = 1L,
    val statusKind: Int = 1,
    val hint: Boolean? = false,
    val localHas: Boolean = false,
    val ensureMode: Int = 0,
    val redistMode: Int = 0,
    val statusEpoch: Long = 1L,
    val total: Int = 0,
    val sent: Int = 0,
    val failed: Int = 0,
    val pending: Int = 0,
    val enqueueThrows: Boolean = false,
    val enqueueCancels: Boolean = false,
    val localEpoch: Long = 1L,
)

private data class GskCase212c(
    val seedLocal: Set<Pair<String, Long>> = emptySet(),
    val ops: List<GskOp212c> = emptyList(),
)

private fun coverageComplete212c(
    status: SenderKeyDistributionStatusDto?,
    expectedEpoch: Long,
    localHasSenderKey: Boolean,
): Boolean {
    if (!localHasSenderKey || status == null || status.epoch < expectedEpoch) return false
    if (status.total == 0) return true
    return status.pending == 0 && status.failed == 0 && status.sent >= status.total
}

private fun gskOracle212c(c: GskCase212c): String {
    val effects = mutableListOf<String>()
    val local = c.seedLocal.toMutableSet()
    fun status(op: GskOp212c): SenderKeyDistributionStatusDto? = when (op.statusKind) {
        0 -> null
        else -> SenderKeyDistributionStatusDto(
            chatId = op.chatId,
            epoch = op.statusEpoch,
            total = op.total,
            sent = op.sent,
            failed = op.failed,
            pending = op.pending,
        )
    }
    // 入队尝试：先记调用，再分正常 / 抛错 / 取消三路。
    fun enqueueAttempt(op: GskOp212c, reason: String): Int {
        effects += "ENQ:" + encStr212c(op.chatId) + ":" + op.epoch + ":" + encStr212c(reason)
        return when {
            op.enqueueCancels -> 2
            op.enqueueThrows -> 1
            else -> 0
        }
    }
    // callLabel：生产侧 runAutomatic 先调 ensureCoverage、runManual 先调 redistribute，
    // oracle 之前漏记了这一步（ENS:/RED: 行），于是每条 runManual 用例都少一行。
    fun evaluate(
        op: GskOp212c,
        prefix: String,
        callLabel: String,
        mode: Int,
        boomMsg: String,
        throwMsg: String,
        cancelMsg: String,
    ): String {
        effects += callLabel + ":" + encStr212c(op.chatId) + ":" + op.epoch
        val result: String
        when (mode) {
            0 -> result = "OK"
            1 -> result = "OKNULL"
            2 -> result = "FAIL"
            3 -> result = "THROW"
            else -> result = "CANCEL"
        }
        if (result == "CANCEL") return "T:" + encStr212c(cancelMsg)
        if (result == "THROW" || result == "FAIL") {
            val err = if (result == "THROW") throwMsg else boomMsg
            val enq = enqueueAttempt(op, prefix + "_failed:" + err)
            if (enq == 2) return "T:" + encStr212c("enqueue cancelled")
            val rq = if (enq == 1) "enqueue boom" else null
            return "F:" + encStr212c(err) + ":" + (rq?.let { encStr212c(it) } ?: "~")
        }
        val st = if (result == "OKNULL") null else status(op)
        val hasLocal = (op.chatId to op.epoch) in local
        effects += "HAS:" + encStr212c(op.chatId) + ":" + op.epoch + ":" + bit212c(hasLocal)
        if (coverageComplete212c(st, op.epoch, hasLocal)) {
            return "R:" + (st?.let { statusEnc212c(it) } ?: "~") + ":" + bit212c(hasLocal)
        }
        val enq = enqueueAttempt(op, prefix + "_incomplete")
        if (enq == 2) return "T:" + encStr212c("enqueue cancelled")
        val rq = if (enq == 1) "enqueue boom" else null
        return "P:" + (st?.let { statusEnc212c(it) } ?: "~") + ":" + bit212c(hasLocal) + ":" +
            encStr212c("sender_key_coverage_incomplete") + ":" +
            (rq?.let { encStr212c(it) } ?: "~")
    }
    for (op in c.ops) {
        val out = when (op.kind) {
            0 -> {
                if (op.chatId.isBlank() || op.epoch <= 0L) {
                    "S"
                } else if (coverageComplete212c(status(op), op.epoch, op.hint == true)) {
                    "S"
                } else {
                    evaluate(op, "auto", "ENS", op.ensureMode, "ensure boom", "ensure throw", "ensure cancelled")
                }
            }
            1 -> {
                if (op.chatId.isBlank() || op.epoch <= 0L) {
                    "F:" + encStr212c("group_epoch_unknown") + ":~"
                } else {
                    evaluate(op, "manual", "RED", op.redistMode, "redist boom", "redist throw", "redist cancelled")
                }
            }
            2 -> {
                val pair = op.chatId to op.localEpoch
                if (pair in local) local.remove(pair) else local.add(pair)
                "LOC:" + encStr212c(op.chatId) + ":" + op.localEpoch + ":" + bit212c(pair in local)
            }
            else -> "CC:" + bit212c(coverageComplete212c(status(op), op.epoch, op.localHas))
        }
        effects += "OUT:" + out
    }
    return effects.joinToString(",")
}

private suspend fun gskProd212c(c: GskCase212c): String {
    val effects = mutableListOf<String>()
    val local = c.seedLocal.toMutableSet()
    var currentOp = GskOp212c(0)
    fun status(op: GskOp212c): SenderKeyDistributionStatusDto? = when (op.statusKind) {
        0 -> null
        else -> SenderKeyDistributionStatusDto(
            chatId = op.chatId,
            epoch = op.statusEpoch,
            total = op.total,
            sent = op.sent,
            failed = op.failed,
            pending = op.pending,
        )
    }
    fun coverageCall(op: GskOp212c, mode: Int, boomMsg: String, throwMsg: String, cancelMsg: String): Result<SenderKeyDistributionStatusDto?> {
        when (mode) {
            1 -> return Result.success(null)
            2 -> return Result.failure(IllegalStateException(boomMsg))
            3 -> throw IllegalStateException(throwMsg)
            4 -> throw CancellationException(cancelMsg)
        }
        return Result.success(status(op))
    }
    val coordinator = GroupSenderKeyMaintenanceCoordinator(
        ensureCoverage = { conv, epoch ->
            effects += "ENS:" + encStr212c(conv) + ":" + epoch
            coverageCall(currentOp, currentOp.ensureMode, "ensure boom", "ensure throw", "ensure cancelled")
        },
        redistribute = { conv, epoch ->
            effects += "RED:" + encStr212c(conv) + ":" + epoch
            coverageCall(currentOp, currentOp.redistMode, "redist boom", "redist throw", "redist cancelled")
        },
        hasLocalSenderKey = { conv, epoch ->
            val has = (conv to epoch) in local
            effects += "HAS:" + encStr212c(conv) + ":" + epoch + ":" + bit212c(has)
            has
        },
        enqueueRetry = { conv, epoch, reason ->
            effects += "ENQ:" + encStr212c(conv) + ":" + epoch + ":" + encStr212c(reason)
            if (currentOp.enqueueCancels) throw CancellationException("enqueue cancelled")
            if (currentOp.enqueueThrows) throw IllegalStateException("enqueue boom")
        },
    )
    fun outcomeEnc212c(o: GroupSenderKeyMaintenanceOutcome): String = when (o) {
        GroupSenderKeyMaintenanceOutcome.Skipped -> "S"
        is GroupSenderKeyMaintenanceOutcome.Ready ->
            "R:" + (o.status?.let { statusEnc212c(it) } ?: "~") + ":" + bit212c(o.localHasSenderKey)
        is GroupSenderKeyMaintenanceOutcome.Pending ->
            "P:" + (o.status?.let { statusEnc212c(it) } ?: "~") + ":" + bit212c(o.localHasSenderKey) +
                ":" + encStr212c(o.error.message ?: "?") + ":" +
                (o.retryQueueError?.message?.let { encStr212c(it) } ?: "~")
        is GroupSenderKeyMaintenanceOutcome.Failed ->
            "F:" + encStr212c(o.error.message ?: "?") + ":" +
                (o.retryQueueError?.message?.let { encStr212c(it) } ?: "~")
    }
    for (op in c.ops) {
        currentOp = op
        val out = when (op.kind) {
            0 -> {
                try {
                    outcomeEnc212c(
                        coordinator.runAutomatic(op.chatId, op.epoch, status(op), op.hint),
                    )
                } catch (cancelled: CancellationException) {
                    "T:" + encStr212c(cancelled.message ?: "?")
                }
            }
            1 -> {
                try {
                    outcomeEnc212c(coordinator.runManual(op.chatId, op.epoch))
                } catch (cancelled: CancellationException) {
                    "T:" + encStr212c(cancelled.message ?: "?")
                }
            }
            2 -> {
                val pair = op.chatId to op.localEpoch
                if (pair in local) local.remove(pair) else local.add(pair)
                "LOC:" + encStr212c(op.chatId) + ":" + op.localEpoch + ":" + bit212c(pair in local)
            }
            else -> "CC:" + bit212c(
                GroupSenderKeyMaintenanceCoordinator.coverageComplete(status(op), op.epoch, op.localHas),
            )
        }
        effects += "OUT:" + out
    }
    return effects.joinToString(",")
}

private val GSK_CHAT_IDS212c = listOf("", " ", "chat-1", "chat-2")
private val GSK_EPOCHS212c = listOf(-1L, 0L, 1L, 2L)

private fun randomGskOp212c(r: Random): GskOp212c = GskOp212c(
    kind = r.nextInt(4),
    chatId = GSK_CHAT_IDS212c[r.nextInt(GSK_CHAT_IDS212c.size)],
    epoch = GSK_EPOCHS212c[r.nextInt(GSK_EPOCHS212c.size)],
    statusKind = r.nextInt(2),
    hint = listOf<Boolean?>(null, true, false)[r.nextInt(3)],
    localHas = r.nextInt(2) == 0,
    ensureMode = r.nextInt(5),
    redistMode = r.nextInt(5),
    statusEpoch = GSK_EPOCHS212c[r.nextInt(GSK_EPOCHS212c.size)],
    total = r.nextInt(0, 4),
    sent = r.nextInt(0, 4),
    failed = r.nextInt(0, 3),
    pending = r.nextInt(0, 3),
    enqueueThrows = r.nextInt(4) == 0,
    enqueueCancels = r.nextInt(8) == 0,
    localEpoch = GSK_EPOCHS212c[r.nextInt(GSK_EPOCHS212c.size)],
)

private fun randomGskCase212c(r: Random): GskCase212c = GskCase212c(
    seedLocal = setOf("chat-1" to 1L, "chat-2" to 2L).filter { r.nextInt(2) == 0 }.toSet(),
    ops = List(r.nextInt(0, 9)) { randomGskOp212c(r) },
)

private fun boundaryGskCase212c(r: Random): GskCase212c {
    val auto = GskOp212c(0, chatId = "chat-1", epoch = 1L)
    val base = GskCase212c(ops = listOf(auto))
    return when (r.nextInt(24)) {
        0 -> base.copy(ops = listOf(auto.copy(chatId = "")))
        1 -> base.copy(ops = listOf(auto.copy(epoch = 0L)))
        2 -> base.copy(ops = listOf(auto.copy(statusKind = 1, statusEpoch = 1L, total = 0, hint = true)))
        3 -> base.copy(ops = listOf(auto.copy(statusKind = 1, statusEpoch = 0L, hint = true)))
        4 -> base.copy(ops = listOf(auto.copy(statusKind = 0, hint = true)))
        5 -> base.copy(ops = listOf(auto.copy(statusKind = 1, statusEpoch = 1L, total = 3, sent = 3, hint = false), GskOp212c(2, chatId = "chat-1", localEpoch = 1L), auto.copy(statusKind = 1, statusEpoch = 1L, total = 3, sent = 3, hint = false)))
        6 -> base.copy(ops = listOf(auto.copy(ensureMode = 2)))
        7 -> base.copy(ops = listOf(auto.copy(ensureMode = 3)))
        8 -> base.copy(ops = listOf(auto.copy(ensureMode = 4)))
        9 -> base.copy(ops = listOf(auto.copy(ensureMode = 0, statusKind = 1, total = 2, sent = 1, enqueueThrows = true)))
        10 -> base.copy(ops = listOf(auto.copy(ensureMode = 0, statusKind = 1, total = 2, sent = 1, enqueueCancels = true)))
        11 -> base.copy(ops = listOf(GskOp212c(1, chatId = "", epoch = 1L)))
        12 -> base.copy(ops = listOf(GskOp212c(1, chatId = "chat-1", epoch = 0L)))
        13 -> base.copy(ops = listOf(GskOp212c(1, chatId = "chat-1", epoch = 1L, redistMode = 2)))
        14 -> base.copy(ops = listOf(GskOp212c(1, chatId = "chat-1", epoch = 1L, redistMode = 4)))
        15 -> base.copy(ops = listOf(GskOp212c(1, chatId = "chat-1", epoch = 1L, redistMode = 0, statusKind = 1, total = 0)))
        16 -> base.copy(ops = listOf(GskOp212c(3, chatId = "chat-1", epoch = 1L, statusKind = 1, statusEpoch = 1L, total = 0, localHas = true)))
        17 -> base.copy(ops = listOf(GskOp212c(3, chatId = "chat-1", epoch = 2L, statusKind = 1, statusEpoch = 1L, total = 0, localHas = true)))
        18 -> base.copy(ops = listOf(GskOp212c(3, chatId = "chat-1", epoch = 1L, statusKind = 1, statusEpoch = 1L, total = 2, sent = 1, pending = 1, localHas = true)))
        19 -> base.copy(ops = listOf(GskOp212c(3, chatId = "chat-1", epoch = 1L, statusKind = 1, statusEpoch = 1L, total = 2, sent = 2, localHas = true)))
        20 -> base.copy(ops = listOf(GskOp212c(3, chatId = "chat-1", epoch = 1L, statusKind = 1, statusEpoch = 1L, total = 2, sent = 2, failed = 1, localHas = true)))
        21 -> base.copy(ops = listOf(GskOp212c(3, chatId = "chat-1", epoch = 1L, statusKind = 0, localHas = true)))
        22 -> base.copy(ops = listOf(GskOp212c(3, chatId = "chat-1", epoch = 1L, statusKind = 1, statusEpoch = 1L, total = 0, localHas = false)))
        else -> base.copy(ops = listOf(GskOp212c(2, chatId = "chat-1", localEpoch = 1L), auto.copy(ensureMode = 0, statusKind = 1, total = 0)))
    }
}

// ---------- tests ----------

class GroupSenderKeyMaintenanceCoordinatorFuzzTest {

    @Test
    fun randomCases() = runTest {
        val r = Random(212301)
        repeat(300) {
            val c = randomGskCase212c(r)
            assertEquals(gskOracle212c(c), gskProd212c(c))
        }
    }

    @Test
    fun boundaryCases() = runTest {
        val r = Random(212302)
        repeat(200) {
            val c = boundaryGskCase212c(r)
            assertEquals(gskOracle212c(c), gskProd212c(c))
        }
    }

    @Test
    fun pinnedCases() = runTest {
        val cases = listOf(
            GskCase212c(ops = listOf(GskOp212c(0, chatId = "chat-1", epoch = 1L, statusKind = 1, total = 0, hint = true))),
            GskCase212c(ops = listOf(GskOp212c(0, chatId = "chat-1", epoch = 1L, ensureMode = 0, statusKind = 1, total = 2, sent = 1))),
            GskCase212c(ops = listOf(GskOp212c(0, chatId = "chat-1", epoch = 1L, ensureMode = 2, enqueueThrows = true))),
            GskCase212c(ops = listOf(GskOp212c(0, chatId = "chat-1", epoch = 1L, ensureMode = 4))),
            GskCase212c(ops = listOf(GskOp212c(1, chatId = "chat-1", epoch = 1L, redistMode = 0, statusKind = 1, total = 0))),
            GskCase212c(ops = listOf(GskOp212c(1, chatId = "", epoch = 1L))),
            GskCase212c(ops = listOf(GskOp212c(1, chatId = "chat-1", epoch = 1L, redistMode = 3, enqueueCancels = true))),
            GskCase212c(seedLocal = setOf("chat-1" to 1L), ops = listOf(GskOp212c(0, chatId = "chat-1", epoch = 1L, ensureMode = 0, statusKind = 1, total = 2, sent = 2))),
            GskCase212c(ops = listOf(GskOp212c(3, chatId = "chat-1", epoch = 1L, statusKind = 1, statusEpoch = 1L, total = 3, sent = 3, localHas = true))),
            GskCase212c(ops = listOf(GskOp212c(3, chatId = "chat-1", epoch = 1L, statusKind = 1, statusEpoch = 1L, total = 3, sent = 2, pending = 1, localHas = true))),
            GskCase212c(ops = listOf(GskOp212c(2, chatId = "chat-1", localEpoch = 1L), GskOp212c(0, chatId = "chat-1", epoch = 1L, ensureMode = 0, statusKind = 1, total = 0))),
            GskCase212c(ops = emptyList()),
        )
        for (c in cases) {
            assertEquals(gskOracle212c(c), gskProd212c(c))
        }

        // 同 epoch 并发：第二路 claim 失败直接 Skipped，第一路完后 claim 释放。
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val coordinator = GroupSenderKeyMaintenanceCoordinator(
            ensureCoverage = { _, _ ->
                calls++
                if (calls == 1) {
                    entered.complete(Unit)
                    release.await()
                }
                Result.success(
                    SenderKeyDistributionStatusDto("chat-1", 1L, total = 0),
                )
            },
            redistribute = { _, _ -> error("manual must not run here") },
            hasLocalSenderKey = { _, _ -> true },
            enqueueRetry = { _, _, _ -> error("complete coverage must not enqueue") },
        )
        val first = async { coordinator.runAutomatic("chat-1", 1L, null, false) }
        entered.await()
        val second = coordinator.runAutomatic("chat-1", 1L, null, false)
        assertIs<GroupSenderKeyMaintenanceOutcome.Skipped>(second)
        release.complete(Unit)
        val firstOutcome = assertIs<GroupSenderKeyMaintenanceOutcome.Ready>(first.await())
        assertTrue(firstOutcome.localHasSenderKey)
        val third = coordinator.runAutomatic("chat-1", 1L, null, false)
        assertIs<GroupSenderKeyMaintenanceOutcome.Ready>(third)
        assertEquals(2, calls)

        // 入队取消整路重抛；manual 守卫失败不入队。
        var enqueued = 0
        val guardCoordinator = GroupSenderKeyMaintenanceCoordinator(
            ensureCoverage = { _, _ ->
                Result.success(SenderKeyDistributionStatusDto("chat-1", 1L, total = 2, sent = 1))
            },
            redistribute = { _, _ -> error("must not run here") },
            hasLocalSenderKey = { _, _ -> false },
            enqueueRetry = { _, _, _ ->
                enqueued++
                throw CancellationException("enqueue cancelled")
            },
        )
        assertFailsWith<CancellationException> {
            guardCoordinator.runAutomatic("chat-1", 1L, null, false)
        }
        val guardFailed = guardCoordinator.runManual("", 1L)
        val failed = assertIs<GroupSenderKeyMaintenanceOutcome.Failed>(guardFailed)
        assertEquals("group_epoch_unknown", failed.error.message)
        assertEquals(1, enqueued)
    }
}
