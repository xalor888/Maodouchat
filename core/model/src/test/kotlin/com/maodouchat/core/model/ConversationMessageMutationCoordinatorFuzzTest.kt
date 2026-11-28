package com.maodouchat.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

// UTF-16 码元 hex 编码：串里出现分隔符也不怕。
private fun encStr212b(s: String): String {
    val out = StringBuilder()
    for (ch in s) out.append("%04x".format(ch.code))
    return out.toString()
}

private fun bit212b(b: Boolean): String = if (b) "1" else "0"

private const val OWNER212b = "alice"

private fun msg212b(id: String, content: String): Message = Message(
    id = id,
    chatId = "chat-1",
    senderId = OWNER212b,
    content = content,
    type = MessageType.TEXT,
    timestamp = 1L,
)

private fun msgEnc212b(m: Message): String = encStr212b(m.id) + ":" + encStr212b(m.content)

private fun projEnc212b(p: MessageMutationProjection): String = when (p) {
    is MessageMutationProjection.Remove -> "R:" + encStr212b(p.messageId)
    is MessageMutationProjection.Set -> "S:" + msgEnc212b(p.message)
}

// op kind：0 delete，1 revoke，2 edit，3 observeAuthoritative。
private data class MmcOp212b(
    val kind: Int,
    val messageId: String = "m1",
    val content: String = "body",
    val newContent: String = "edited",
    val owner: String = "alice",
    val groupRevision: Long? = null,
    val enqueueThrows: Int = 0,
    val persistThrows: Int = 0,
    val projectThrows: Boolean = false,
    val revokedIdMismatch: Boolean = false,
    val observeKind: Int = 0,
)

private data class MmcCase212b(
    val ops: List<MmcOp212b> = emptyList(),
)

private fun mmcOracle212b(c: MmcCase212b): String {
    val effects = mutableListOf<String>()
    val deleted = mutableSetOf<String>()
    val revoked = mutableSetOf<String>()
    fun shouldRollback(id: String): Boolean = id !in deleted && id !in revoked
    for (op in c.ops) {
        if (op.kind == 3) {
            when (op.observeKind) {
                0 -> {
                    deleted += op.messageId
                    revoked -= op.messageId
                }
                1 -> if (op.messageId !in deleted) revoked += op.messageId
                else -> Unit
            }
            effects += "OBS:" + encStr212b(op.messageId) + ":" + op.observeKind
            continue
        }
        val original = msg212b(op.messageId, op.content)
        val target = when (op.kind) {
            1 -> original.copy(
                id = if (op.revokedIdMismatch) "mismatch-id" else original.id,
                content = op.newContent,
            )
            2 -> original.copy(content = op.newContent)
            else -> original
        }
        val optimistic: MessageMutationProjection = when (op.kind) {
            0 -> MessageMutationProjection.Remove(original.id)
            else -> MessageMutationProjection.Set(target)
        }
        val projections = mutableListOf<MessageMutationProjection>()
        val outcome: String
        if (op.messageId.isBlank() || op.messageId in deleted) {
            outcome = "I"
        } else {
            projections += optimistic
            if (op.projectThrows) {
                outcome = "P:" + encStr212b("ui project failed")
            } else {
                val action = when (op.kind) {
                    0 -> "DELETE"
                    1 -> "REVOKE"
                    else -> "EDIT"
                }
                val failMsg: String?
                val cancelMsg: String?
                // 门面里 revoke 的 id 一致性 require 在 owner 校验之前。
                if (op.kind == 1 && op.revokedIdMismatch) {
                    failMsg = "messaging_v2_revoke_target_mismatch"
                    cancelMsg = null
                } else if (op.owner != OWNER212b) {
                    failMsg = "messaging_v2_owner_session_changed"
                    cancelMsg = null
                } else {
                    // 生产侧对 conversationId 也走 encStr212b；这里写成字面量 chat-1
                    // 会让每一条用例都红。
                    effects += "ENQ:" + encStr212b(original.chatId) + ":" + action + ":" + encStr212b(original.id) + ":" +
                        (op.groupRevision?.toString() ?: "~")
                    when (op.enqueueThrows) {
                        1 -> {
                            failMsg = "outbox unavailable"
                            cancelMsg = null
                        }
                        2 -> {
                            failMsg = null
                            cancelMsg = "cancel before commit"
                        }
                        else -> {
                            failMsg = null
                            cancelMsg = null
                        }
                    }
                }
                outcome = when {
                    cancelMsg != null -> {
                        if (shouldRollback(op.messageId)) {
                            projections += MessageMutationProjection.Set(original)
                        }
                        "T:" + encStr212b(cancelMsg)
                    }
                    failMsg != null -> {
                        if (shouldRollback(op.messageId)) {
                            projections += MessageMutationProjection.Set(original)
                            "F:" + encStr212b(failMsg) + ":1"
                        } else {
                            "A:" + bit212b(op.kind != 2) + ":~:1"
                        }
                    }
                    else -> {
                        // 已提交：本地投影失败只记为 warning，不回滚。
                        when (op.kind) {
                            0 -> effects += "PDEL:" + encStr212b(original.id)
                            1 -> effects += "PREV:" + encStr212b(original.id) + ":" + msgEnc212b(target)
                            else -> effects += "PEDI:" + msgEnc212b(target)
                        }
                        val lpe = when (op.persistThrows) {
                            1 -> "sqlcipher unavailable"
                            2 -> "room cancelled"
                            else -> null
                        }
                        "A:" + bit212b(op.kind != 2) + ":" +
                            (lpe?.let { encStr212b(it) } ?: "~") + ":0"
                    }
                }
            }
        }
        effects += "OUT:" + projections.joinToString("+") { projEnc212b(it) } + "|" + outcome
    }
    return effects.joinToString(",")
}

private suspend fun mmcProd212b(c: MmcCase212b): String {
    val effects = mutableListOf<String>()
    var currentOp = MmcOp212b(0)
    val facade = MessagingV2MutationFacade(
        eventOutbox = MessagingV2EventOutbox { conversationId, event, groupRevision ->
            effects += "ENQ:" + encStr212b(conversationId) + ":" + event.action + ":" +
                encStr212b(event.targetMessageId) + ":" + (groupRevision?.toString() ?: "~")
            when (currentOp.enqueueThrows) {
                1 -> throw IllegalStateException("outbox unavailable")
                2 -> throw CancellationException("cancel before commit")
            }
        },
        persistDeleted = { id ->
            effects += "PDEL:" + encStr212b(id)
            when (currentOp.persistThrows) {
                1 -> throw IllegalStateException("sqlcipher unavailable")
                2 -> throw CancellationException("room cancelled")
            }
        },
        persistRevoked = { id, message ->
            effects += "PREV:" + encStr212b(id) + ":" + msgEnc212b(message)
            when (currentOp.persistThrows) {
                1 -> throw IllegalStateException("sqlcipher unavailable")
                2 -> throw CancellationException("room cancelled")
            }
        },
        persistEdited = { message ->
            effects += "PEDI:" + msgEnc212b(message)
            when (currentOp.persistThrows) {
                1 -> throw IllegalStateException("sqlcipher unavailable")
                2 -> throw CancellationException("room cancelled")
            }
            message
        },
        persistReaction = { _, _, _, _ -> },
        indexMessage = {},
        cleanupAttachment = {},
        refreshConversationPreview = {},
        isOwnerSessionCurrent = { it == OWNER212b },
    )
    val coordinator = ConversationMessageMutationCoordinator(facade)
    for (op in c.ops) {
        currentOp = op
        if (op.kind == 3) {
            val kind = when (op.observeKind) {
                0 -> MessageMutationKind.DELETE
                1 -> MessageMutationKind.REVOKE
                else -> MessageMutationKind.EDIT
            }
            coordinator.observeAuthoritative(op.messageId, kind)
            effects += "OBS:" + encStr212b(op.messageId) + ":" + op.observeKind
            continue
        }
        val original = msg212b(op.messageId, op.content)
        val target = when (op.kind) {
            1 -> original.copy(
                id = if (op.revokedIdMismatch) "mismatch-id" else original.id,
                content = op.newContent,
            )
            2 -> original.copy(content = op.newContent)
            else -> original
        }
        val projections = mutableListOf<MessageMutationProjection>()
        var projectThrew = false
        val project: (MessageMutationProjection) -> Unit = { p ->
            projections += p
            if (op.projectThrows && !projectThrew) {
                projectThrew = true
                throw IllegalStateException("ui project failed")
            }
        }
        val outcome: String = try {
            val result = when (op.kind) {
                0 -> coordinator.delete(original, op.owner, op.groupRevision, project)
                1 -> coordinator.revoke(original, target, op.owner, op.groupRevision, project)
                else -> coordinator.edit(original, target, op.owner, op.groupRevision, project)
            }
            when (result) {
                is ConversationMessageMutationOutcome.Applied ->
                    "A:" + bit212b(result.removePinnedReference) + ":" +
                        (result.localProjectionError?.message?.let { encStr212b(it) } ?: "~") +
                        ":" + bit212b(result.authoritativeElsewhere)
                is ConversationMessageMutationOutcome.Failed ->
                    "F:" + encStr212b(result.error.message ?: "?") + ":" + bit212b(result.rolledBack)
                ConversationMessageMutationOutcome.Ignored -> "I"
            }
        } catch (cancelled: CancellationException) {
            "T:" + encStr212b(cancelled.message ?: "?")
        } catch (projectError: IllegalStateException) {
            "P:" + encStr212b(projectError.message ?: "?")
        }
        effects += "OUT:" + projections.joinToString("+") { projEnc212b(it) } + "|" + outcome
    }
    return effects.joinToString(",")
}

private val MMC_IDS212b = listOf("", "m1", "m2")
private val MMC_CONTENTS212b = listOf("", "body", "edited", "revoked")
private val MMC_OWNERS212b = listOf("alice", "stale-user", "  ", "")

private fun randomMmcOp212b(r: Random): MmcOp212b = MmcOp212b(
    kind = r.nextInt(4),
    messageId = MMC_IDS212b[r.nextInt(MMC_IDS212b.size)],
    content = MMC_CONTENTS212b[r.nextInt(MMC_CONTENTS212b.size)],
    newContent = MMC_CONTENTS212b[r.nextInt(MMC_CONTENTS212b.size)],
    owner = MMC_OWNERS212b[r.nextInt(MMC_OWNERS212b.size)],
    groupRevision = listOf<Long?>(null, 123L)[r.nextInt(2)],
    enqueueThrows = r.nextInt(3),
    persistThrows = r.nextInt(3),
    projectThrows = r.nextInt(6) == 0,
    revokedIdMismatch = r.nextInt(6) == 0,
    observeKind = r.nextInt(3),
)

private fun randomMmcCase212b(r: Random): MmcCase212b = MmcCase212b(
    ops = List(r.nextInt(0, 9)) { randomMmcOp212b(r) },
)

private fun boundaryMmcCase212b(r: Random): MmcCase212b {
    val del = MmcOp212b(0, messageId = "m1")
    val base = MmcCase212b(ops = listOf(del))
    return when (r.nextInt(24)) {
        0 -> base.copy(ops = listOf(del.copy(owner = "stale-user")))
        1 -> base.copy(ops = listOf(del.copy(owner = "  ")))
        2 -> base.copy(ops = listOf(del.copy(enqueueThrows = 1)))
        3 -> base.copy(ops = listOf(del.copy(enqueueThrows = 2)))
        4 -> base.copy(ops = listOf(del.copy(persistThrows = 1)))
        5 -> base.copy(ops = listOf(del.copy(persistThrows = 2)))
        6 -> base.copy(ops = listOf(del.copy(projectThrows = true)))
        7 -> base.copy(ops = listOf(MmcOp212b(1, messageId = "m1", revokedIdMismatch = true)))
        8 -> base.copy(ops = listOf(MmcOp212b(1, messageId = "m1", enqueueThrows = 1)))
        9 -> base.copy(ops = listOf(MmcOp212b(2, messageId = "m1", persistThrows = 1)))
        10 -> base.copy(ops = listOf(MmcOp212b(2, messageId = "m1", persistThrows = 2)))
        11 -> base.copy(ops = listOf(MmcOp212b(3, messageId = "m1", observeKind = 0), del))
        12 -> base.copy(ops = listOf(MmcOp212b(3, messageId = "m1", observeKind = 1), del.copy(enqueueThrows = 1)))
        13 -> base.copy(ops = listOf(MmcOp212b(3, messageId = "m1", observeKind = 1), del.copy(enqueueThrows = 2)))
        14 -> base.copy(ops = listOf(MmcOp212b(3, messageId = "m1", observeKind = 2), del))
        15 -> base.copy(ops = listOf(del, del))
        16 -> base.copy(ops = listOf(del.copy(projectThrows = true), del))
        17 -> base.copy(ops = listOf(MmcOp212b(3, messageId = "m1", observeKind = 0), MmcOp212b(3, messageId = "m1", observeKind = 1), del))
        18 -> base.copy(ops = listOf(MmcOp212b(0, messageId = "")))
        19 -> base.copy(ops = listOf(MmcOp212b(2, messageId = "m1", owner = "", groupRevision = 123L)))
        20 -> base.copy(ops = listOf(MmcOp212b(1, messageId = "m1", persistThrows = 2)))
        21 -> base.copy(ops = listOf(MmcOp212b(1, messageId = "m2", newContent = "revoked", enqueueThrows = 2)))
        22 -> base.copy(ops = listOf(MmcOp212b(3, messageId = "m2", observeKind = 1), MmcOp212b(1, messageId = "m2", enqueueThrows = 1)))
        else -> base.copy(ops = listOf(MmcOp212b(2, messageId = "m1", newContent = "edited", enqueueThrows = 1)))
    }
}

// ---------- tests ----------

class ConversationMessageMutationCoordinatorFuzzTest {

    @Test
    fun randomCases() = runTest {
        val r = Random(212201)
        repeat(300) {
            val c = randomMmcCase212b(r)
            assertEquals(mmcOracle212b(c), mmcProd212b(c))
        }
    }

    @Test
    fun boundaryCases() = runTest {
        val r = Random(212202)
        repeat(200) {
            val c = boundaryMmcCase212b(r)
            assertEquals(mmcOracle212b(c), mmcProd212b(c))
        }
    }

    @Test
    fun pinnedCases() = runTest {
        val cases = listOf(
            MmcCase212b(ops = listOf(MmcOp212b(0, messageId = "m1"))),
            MmcCase212b(ops = listOf(MmcOp212b(0, messageId = "m1", persistThrows = 1))),
            MmcCase212b(ops = listOf(MmcOp212b(1, messageId = "m1", newContent = "revoked"))),
            MmcCase212b(ops = listOf(MmcOp212b(1, messageId = "m1", revokedIdMismatch = true))),
            MmcCase212b(ops = listOf(MmcOp212b(2, messageId = "m1", newContent = "edited", persistThrows = 2))),
            MmcCase212b(ops = listOf(MmcOp212b(2, messageId = "m1", newContent = "edited", enqueueThrows = 2))),
            MmcCase212b(ops = listOf(MmcOp212b(3, messageId = "m1", observeKind = 0), MmcOp212b(2, messageId = "m1", newContent = "edited"))),
            MmcCase212b(ops = listOf(MmcOp212b(3, messageId = "m1", observeKind = 1), MmcOp212b(0, messageId = "m1", enqueueThrows = 1))),
            MmcCase212b(ops = listOf(MmcOp212b(0, messageId = "m1", projectThrows = true), MmcOp212b(0, messageId = "m1"))),
            MmcCase212b(ops = listOf(MmcOp212b(0, messageId = "m1"), MmcOp212b(0, messageId = "m1"))),
            MmcCase212b(ops = listOf(MmcOp212b(0, messageId = ""))),
            MmcCase212b(ops = emptyList()),
        )
        for (c in cases) {
            assertEquals(mmcOracle212b(c), mmcProd212b(c))
        }
    }
}
