package com.maodouchat.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

// UTF-16 码元 hex 编码：串里出现分隔符也不怕。
private fun encStr212a(s: String): String {
    val out = StringBuilder()
    for (ch in s) out.append("%04x".format(ch.code))
    return out.toString()
}

private fun bit212a(b: Boolean): String = if (b) "1" else "0"

private val ALICE212a = GroupMessagingSession("alice", "tok", 1)
private val BOB212a = GroupMessagingSession("bob", "tok-b", 2)

private fun session212a(kind: Int): GroupMessagingSession? = when (kind) {
    0 -> null
    1 -> ALICE212a
    2 -> BOB212a
    3 -> GroupMessagingSession("", "tok", 1)
    4 -> GroupMessagingSession("alice", "", 1)
    else -> GroupMessagingSession("alice", "tok", 0)
}

private fun statusEnc212a(s: SenderKeyDistributionStatusDto): String = listOf(
    encStr212a(s.chatId),
    s.epoch.toString(),
    s.total.toString(),
    s.sent.toString(),
    s.failed.toString(),
    s.pending.toString(),
).joinToString(":")

// op kind：0 invalidateSenderKey，1 ensureSenderKeyCoverage，
// 2 redistributeNow，3 hasLocalSenderKey，4 getSenderKeyCoverageStatus，
// 5 enqueueCoverageRetry，6 setSession，7 setMaterial。
private data class GmcOp212a(
    val kind: Int,
    val chatId: String = "chat-1",
    val owner: String = "alice",
    val newRevision: Long? = null,
    val epoch: Long = 1L,
    val statusEpochNull: Boolean = false,
    val reason: String = "retry",
    val flipInPrepare: Boolean = false,
    val flipInLocal: Boolean = false,
    val reconcileThrows: Int = 0,
    val ensureThrows: Int = 0,
    val ensureFlipsSession: Boolean = false,
    val redistributeOk: Boolean = true,
    val redistributeThrows: Int = 0,
    val fetchThrows: Int = 0,
    val fetchFlipsSession: Boolean = false,
    val total: Int = 0,
    val sent: Int = 0,
    val failed: Int = 0,
    val pending: Int = 0,
    val newSessionKind: Int = 1,
    val materialEpoch: Long = 1L,
)

private data class GmcCase212a(
    val seedSessionKind: Int = 1,
    val seedMaterial: Set<Pair<String, Long>> = emptySet(),
    val ops: List<GmcOp212a> = emptyList(),
)

private fun sessionOk212a(s: GroupMessagingSession?): Boolean =
    s != null && s.ownerUserId.isNotBlank() && s.authToken.isNotBlank() && s.deviceId > 0

private fun gmcOracle212a(c: GmcCase212a): String {
    val effects = mutableListOf<String>()
    var session = session212a(c.seedSessionKind)
    val material = c.seedMaterial.toMutableSet()
    fun status(op: GmcOp212a, epochNullable: Boolean = false): SenderKeyDistributionStatusDto = SenderKeyDistributionStatusDto(
        chatId = op.chatId,
        epoch = if (epochNullable && op.statusEpochNull) 0L else op.epoch,
        total = op.total,
        sent = op.sent,
        failed = op.failed,
        pending = op.pending,
    )
    // fetch 前后各一次 liveSession 校验；任一失败即取消重抛。
    fun liveOk(owner: String): Boolean = sessionOk212a(session) && session?.ownerUserId == owner
    // epochNullable：只有 getSenderKeyCoverageStatus 这条路径会把 epoch 传成 null；
    // ensure/redistribute 两条路径生产侧传的都是非空 epoch。
    fun fetch(op: GmcOp212a, owner: String, epochNullable: Boolean = false): String {
        if (!liveOk(owner)) return "T:sender_key_session_changed"
        val epochText = if (epochNullable && op.statusEpochNull) "~" else op.epoch.toString()
        effects += "FETCH:" + encStr212a(session!!.authToken) + ":" + encStr212a(op.chatId) + ":" +
            epochText + ":" + session!!.deviceId
        when (op.fetchThrows) {
            1 -> return "F:fetch boom"
            2 -> return "T:fetch cancelled"
        }
        if (op.fetchFlipsSession) session = BOB212a
        if (!liveOk(owner)) return "T:sender_key_session_changed"
        return "S:" + statusEnc212a(status(op, epochNullable))
    }
    for (op in c.ops) {
        val out = when (op.kind) {
            0 -> {
                if (op.chatId.isBlank() || op.owner.isBlank() || session?.ownerUserId != op.owner) {
                    ""
                } else {
                    val rev = op.newRevision?.takeIf { it > 0L }
                    effects += "PREP:" + encStr212a(op.owner) + ":" + encStr212a(op.chatId) + ":" +
                        (rev?.toString() ?: "~") + ":1000"
                    if (op.flipInPrepare) session = BOB212a
                    if (session?.ownerUserId != op.owner) {
                        ""
                    } else {
                        effects += "LOCAL:" + encStr212a(op.chatId)
                        if (op.flipInLocal) session = BOB212a
                        if (session?.ownerUserId != op.owner) {
                            ""
                        } else {
                            effects += "RECON:" + encStr212a(op.chatId) + ":" + encStr212a(op.owner)
                            when (op.reconcileThrows) {
                                1 -> {
                                    effects += "RECONFAIL:" + encStr212a(op.chatId) + ":" +
                                        encStr212a("reconcile boom")
                                    ""
                                }
                                2 -> "T:reconcile cancelled"
                                else -> ""
                            }
                        }
                    }
                }
            }
            1 -> {
                if (op.chatId.isBlank() || op.epoch <= 0L) {
                    "F:group_epoch_unknown"
                } else if (!sessionOk212a(session)) {
                    "F:sender_key_session_missing"
                } else {
                    val owner = session!!.ownerUserId
                    effects += "ENSURE:" + encStr212a(op.chatId) + ":" + op.epoch
                    when (op.ensureThrows) {
                        1 -> "F:ensure boom"
                        2 -> "T:ensure cancelled"
                        else -> {
                            if (op.ensureFlipsSession) session = BOB212a
                            fetch(op, owner)
                        }
                    }
                }
            }
            2 -> {
                if (op.chatId.isBlank() || op.epoch <= 0L) {
                    "F:group_epoch_unknown"
                } else if (!sessionOk212a(session)) {
                    "F:sender_key_session_missing"
                } else {
                    val owner = session!!.ownerUserId
                    effects += "REDIST:" + encStr212a(op.chatId)
                    when (op.redistributeThrows) {
                        1 -> "F:redistribute boom"
                        2 -> "T:redistribute cancelled"
                        else -> {
                            if (!op.redistributeOk) {
                                effects += "ENSURE:" + encStr212a(op.chatId) + ":" + op.epoch
                                when (op.ensureThrows) {
                                    1 -> "F:ensure boom"
                                    2 -> "T:ensure cancelled"
                                    else -> {
                                        if (op.ensureFlipsSession) session = BOB212a
                                        fetch(op, owner)
                                    }
                                }
                            } else {
                                fetch(op, owner)
                            }
                        }
                    }
                }
            }
            3 -> "H:" + bit212a(
                op.chatId.isNotBlank() && op.epoch > 0L && (op.chatId to op.epoch) in material,
            )
            4 -> {
                if (op.chatId.isBlank()) {
                    "F:group_chat_id_missing"
                } else if (!sessionOk212a(session)) {
                    "F:sender_key_session_missing"
                } else {
                    fetch(op, session!!.ownerUserId, epochNullable = true)
                }
            }
            5 -> {
                if (op.chatId.isBlank() || op.epoch <= 0L || op.reason.isBlank() ||
                    !sessionOk212a(session)
                ) {
                    ""
                } else {
                    effects += "ENQ:" + encStr212a(op.chatId) + ":" + op.epoch + ":" +
                        encStr212a(op.reason)
                    ""
                }
            }
            6 -> {
                session = session212a(op.newSessionKind)
                "SESS:" + op.newSessionKind
            }
            else -> {
                val pair = op.chatId to op.materialEpoch
                if (pair in material) material.remove(pair) else material.add(pair)
                "MAT:" + encStr212a(op.chatId) + ":" + op.materialEpoch + ":" +
                    bit212a(pair in material)
            }
        }
        effects += "OUT:" + out
    }
    return effects.joinToString(",")
}

private suspend fun gmcProd212a(c: GmcCase212a): String {
    val effects = mutableListOf<String>()
    var session = session212a(c.seedSessionKind)
    val material = c.seedMaterial.toMutableSet()
    var currentOp = GmcOp212a(0)
    val coordinator = GroupMessagingCoordinator(
        currentSession = { session },
        invalidatePreparedEpoch = { owner, conv, rev, now ->
            effects += "PREP:" + encStr212a(owner) + ":" + encStr212a(conv) + ":" +
                (rev?.toString() ?: "~") + ":" + now
            if (currentOp.flipInPrepare) session = BOB212a
        },
        invalidateLocalSenderKey = { conv ->
            effects += "LOCAL:" + encStr212a(conv)
            if (currentOp.flipInLocal) session = BOB212a
        },
        reconcileAttachments = { conv, owner ->
            effects += "RECON:" + encStr212a(conv) + ":" + encStr212a(owner)
            when (currentOp.reconcileThrows) {
                1 -> throw IllegalStateException("reconcile boom")
                2 -> throw CancellationException("reconcile cancelled")
            }
        },
        ensureCoverageNow = { conv, epoch ->
            effects += "ENSURE:" + encStr212a(conv) + ":" + epoch
            when (currentOp.ensureThrows) {
                1 -> throw IllegalStateException("ensure boom")
                2 -> throw CancellationException("ensure cancelled")
            }
            if (currentOp.ensureFlipsSession) session = BOB212a
        },
        redistributeCoverageNow = { conv ->
            effects += "REDIST:" + encStr212a(conv)
            when (currentOp.redistributeThrows) {
                1 -> throw IllegalStateException("redistribute boom")
                2 -> throw CancellationException("redistribute cancelled")
            }
            currentOp.redistributeOk
        },
        fetchCoverageStatus = { token, conv, epoch, device ->
            effects += "FETCH:" + encStr212a(token) + ":" + encStr212a(conv) + ":" +
                (epoch?.toString() ?: "~") + ":" + device
            when (currentOp.fetchThrows) {
                1 -> throw IllegalStateException("fetch boom")
                2 -> throw CancellationException("fetch cancelled")
            }
            if (currentOp.fetchFlipsSession) session = BOB212a
            SenderKeyDistributionStatusDto(
                chatId = conv,
                epoch = epoch ?: 0L,
                total = currentOp.total,
                sent = currentOp.sent,
                failed = currentOp.failed,
                pending = currentOp.pending,
            )
        },
        hasLocalSenderKeyMaterial = { conv, epoch -> (conv to epoch) in material },
        enqueueCoverageRetryCommand = { conv, epoch, reason ->
            effects += "ENQ:" + encStr212a(conv) + ":" + epoch + ":" + encStr212a(reason)
        },
        onAttachmentReconciliationFailure = { conv, error ->
            effects += "RECONFAIL:" + encStr212a(conv) + ":" + encStr212a(error.message ?: "?")
        },
        clock = { 1000L },
    )
    suspend fun runCase(op: GmcOp212a): String {
        currentOp = op
        return when (op.kind) {
            0 -> {
                try {
                    coordinator.invalidateSenderKey(op.chatId, op.owner, op.newRevision)
                    ""
                } catch (cancelled: CancellationException) {
                    "T:" + (cancelled.message ?: "?")
                }
            }
            1 -> {
                try {
                    coordinator.ensureSenderKeyCoverage(op.chatId, op.epoch).fold(
                        onSuccess = { "S:" + (it?.let { s -> statusEnc212a(s) } ?: "~") },
                        onFailure = { "F:" + (it.message ?: "?") },
                    )
                } catch (cancelled: CancellationException) {
                    "T:" + (cancelled.message ?: "?")
                }
            }
            2 -> {
                try {
                    coordinator.redistributeNow(op.chatId, op.epoch).fold(
                        onSuccess = { "S:" + (it?.let { s -> statusEnc212a(s) } ?: "~") },
                        onFailure = { "F:" + (it.message ?: "?") },
                    )
                } catch (cancelled: CancellationException) {
                    "T:" + (cancelled.message ?: "?")
                }
            }
            3 -> "H:" + bit212a(coordinator.hasLocalSenderKey(op.chatId, op.epoch))
            4 -> {
                try {
                    coordinator.getSenderKeyCoverageStatus(
                        op.chatId,
                        if (op.statusEpochNull) null else op.epoch,
                    ).fold(
                        onSuccess = { "S:" + statusEnc212a(it) },
                        onFailure = { "F:" + (it.message ?: "?") },
                    )
                } catch (cancelled: CancellationException) {
                    "T:" + (cancelled.message ?: "?")
                }
            }
            5 -> {
                coordinator.enqueueCoverageRetry(op.chatId, op.epoch, op.reason)
                ""
            }
            6 -> {
                session = session212a(op.newSessionKind)
                "SESS:" + op.newSessionKind
            }
            else -> {
                val pair = op.chatId to op.materialEpoch
                if (pair in material) material.remove(pair) else material.add(pair)
                "MAT:" + encStr212a(op.chatId) + ":" + op.materialEpoch + ":" +
                    bit212a(pair in material)
            }
        }
    }
    for (op in c.ops) {
        effects += "OUT:" + runCase(op)
    }
    return effects.joinToString(",")
}

private val GMC_CHAT_IDS212a = listOf("", " ", "chat-1", "chat-2")
private val GMC_OWNERS212a = listOf("alice", "bob", "", " ")
private val GMC_EPOCHS212a = listOf(-1L, 0L, 1L, 2L)
private val GMC_REASONS212a = listOf("", " ", "retry", "auto_failed:x")

private fun randomGmcOp212a(r: Random): GmcOp212a = GmcOp212a(
    kind = r.nextInt(8),
    chatId = GMC_CHAT_IDS212a[r.nextInt(GMC_CHAT_IDS212a.size)],
    owner = GMC_OWNERS212a[r.nextInt(GMC_OWNERS212a.size)],
    newRevision = listOf<Long?>(null, -1L, 0L, 1L, 5L)[r.nextInt(5)],
    epoch = GMC_EPOCHS212a[r.nextInt(GMC_EPOCHS212a.size)],
    statusEpochNull = r.nextInt(2) == 0,
    reason = GMC_REASONS212a[r.nextInt(GMC_REASONS212a.size)],
    flipInPrepare = r.nextInt(4) == 0,
    flipInLocal = r.nextInt(4) == 0,
    reconcileThrows = r.nextInt(3),
    ensureThrows = r.nextInt(3),
    ensureFlipsSession = r.nextInt(4) == 0,
    redistributeOk = r.nextInt(2) == 0,
    redistributeThrows = r.nextInt(3),
    fetchThrows = r.nextInt(3),
    fetchFlipsSession = r.nextInt(4) == 0,
    total = r.nextInt(0, 4),
    sent = r.nextInt(0, 4),
    failed = r.nextInt(0, 3),
    pending = r.nextInt(0, 3),
    newSessionKind = r.nextInt(6),
    materialEpoch = GMC_EPOCHS212a[r.nextInt(GMC_EPOCHS212a.size)],
)

private fun randomGmcCase212a(r: Random): GmcCase212a = GmcCase212a(
    seedSessionKind = r.nextInt(6),
    seedMaterial = setOf("chat-1" to 1L, "chat-2" to 2L).filter { r.nextInt(2) == 0 }.toSet(),
    ops = List(r.nextInt(0, 9)) { randomGmcOp212a(r) },
)

private fun boundaryGmcCase212a(r: Random): GmcCase212a {
    val base = GmcCase212a(seedSessionKind = 1)
    return when (r.nextInt(24)) {
        0 -> base.copy(ops = listOf(GmcOp212a(0, chatId = "", owner = "alice")))
        1 -> base.copy(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "")))
        2 -> base.copy(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "bob")))
        3 -> base.copy(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "alice", newRevision = 0L)))
        4 -> base.copy(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "alice", newRevision = 5L)))
        5 -> base.copy(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "alice", flipInPrepare = true)))
        6 -> base.copy(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "alice", flipInLocal = true)))
        7 -> base.copy(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "alice", reconcileThrows = 1)))
        8 -> base.copy(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "alice", reconcileThrows = 2)))
        9 -> base.copy(ops = listOf(GmcOp212a(1, chatId = "", epoch = 1L)))
        10 -> base.copy(ops = listOf(GmcOp212a(1, chatId = "chat-1", epoch = 0L)))
        11 -> base.copy(seedSessionKind = 0, ops = listOf(GmcOp212a(1, chatId = "chat-1", epoch = 1L)))
        12 -> base.copy(ops = listOf(GmcOp212a(1, chatId = "chat-1", epoch = 1L, ensureThrows = 1)))
        13 -> base.copy(ops = listOf(GmcOp212a(1, chatId = "chat-1", epoch = 1L, ensureFlipsSession = true)))
        14 -> base.copy(ops = listOf(GmcOp212a(1, chatId = "chat-1", epoch = 1L, fetchThrows = 2)))
        15 -> base.copy(ops = listOf(GmcOp212a(2, chatId = "chat-1", epoch = 1L, redistributeOk = false)))
        16 -> base.copy(ops = listOf(GmcOp212a(2, chatId = "chat-1", epoch = 1L, redistributeThrows = 1)))
        17 -> base.copy(ops = listOf(GmcOp212a(2, chatId = "chat-1", epoch = 1L, fetchFlipsSession = true)))
        18 -> base.copy(ops = listOf(GmcOp212a(3, chatId = "chat-1", epoch = 1L), GmcOp212a(7, chatId = "chat-1", materialEpoch = 1L), GmcOp212a(3, chatId = "chat-1", epoch = 1L)))
        19 -> base.copy(ops = listOf(GmcOp212a(4, chatId = "", epoch = 1L)))
        20 -> base.copy(seedSessionKind = 4, ops = listOf(GmcOp212a(4, chatId = "chat-1", epoch = 1L)))
        21 -> base.copy(ops = listOf(GmcOp212a(4, chatId = "chat-1", epoch = 1L, statusEpochNull = true)))
        22 -> base.copy(ops = listOf(GmcOp212a(5, chatId = "chat-1", epoch = 1L, reason = "")))
        else -> base.copy(ops = listOf(GmcOp212a(6, newSessionKind = 0), GmcOp212a(5, chatId = "chat-1", epoch = 1L, reason = "retry")))
    }
}

// ---------- tests ----------

class GroupMessagingCoordinatorFuzzTest {

    @Test
    fun randomCases() = runTest {
        val r = Random(212101)
        repeat(300) {
            val c = randomGmcCase212a(r)
            assertEquals(gmcOracle212a(c), gmcProd212a(c))
        }
    }

    @Test
    fun boundaryCases() = runTest {
        val r = Random(212102)
        repeat(200) {
            val c = boundaryGmcCase212a(r)
            assertEquals(gmcOracle212a(c), gmcProd212a(c))
        }
    }

    @Test
    fun pinnedCases() = runTest {
        val cases = listOf(
            GmcCase212a(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "alice", newRevision = 3L))),
            GmcCase212a(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "alice", flipInPrepare = true, flipInLocal = true))),
            GmcCase212a(ops = listOf(GmcOp212a(0, chatId = "chat-1", owner = "alice", reconcileThrows = 1))),
            GmcCase212a(ops = listOf(GmcOp212a(1, chatId = "chat-1", epoch = 2L, total = 3, sent = 3))),
            GmcCase212a(ops = listOf(GmcOp212a(1, chatId = "chat-1", epoch = 2L, ensureThrows = 2))),
            GmcCase212a(ops = listOf(GmcOp212a(2, chatId = "chat-1", epoch = 2L, redistributeOk = false, ensureFlipsSession = true))),
            GmcCase212a(ops = listOf(GmcOp212a(2, chatId = "chat-1", epoch = 2L, redistributeOk = true, fetchThrows = 1))),
            GmcCase212a(seedMaterial = setOf("chat-1" to 1L), ops = listOf(GmcOp212a(3, chatId = "chat-1", epoch = 1L))),
            GmcCase212a(ops = listOf(GmcOp212a(3, chatId = "chat-1", epoch = 0L))),
            GmcCase212a(ops = listOf(GmcOp212a(4, chatId = "chat-1", epoch = 1L, statusEpochNull = true, fetchFlipsSession = true))),
            GmcCase212a(ops = listOf(GmcOp212a(5, chatId = "chat-1", epoch = 1L, reason = "retry"))),
            GmcCase212a(seedSessionKind = 5, ops = listOf(GmcOp212a(5, chatId = "chat-1", epoch = 1L, reason = "retry"))),
            GmcCase212a(ops = emptyList()),
        )
        for (c in cases) {
            assertEquals(gmcOracle212a(c), gmcProd212a(c))
        }
    }
}
