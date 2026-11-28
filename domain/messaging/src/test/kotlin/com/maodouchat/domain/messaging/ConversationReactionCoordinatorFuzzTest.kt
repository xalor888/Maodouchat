package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageReaction
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.MessagingV2EventOutbox
import com.maodouchat.core.model.MessagingV2MutationFacade
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

private fun encStr213b(s: String): String {
    val out = StringBuilder()
    for (ch in s) out.append("%04x".format(ch.code))
    return out.toString()
}

private fun opt213b(s: String?): String = s?.let { encStr213b(it) } ?: "~"

private fun rxnEnc213b(list: List<MessageReaction>): String =
    list.joinToString("|") { encStr213b(it.userId) + ":" + encStr213b(it.emoji) + ":" + it.reactedAt }

private fun msgEnc213b(m: Message?): String =
    m?.let { encStr213b(it.id) + ":" + it.type.name + ":" + rxnEnc213b(it.reactions) } ?: "~"

private fun errEnc213b(cls: String?, msg: String?): String =
    if (cls == null) "~" else cls + ":" + opt213b(msg)

// enqueueFault：0 成功、1 抛 RT 带消息、2 抛 RT 空消息、3 抛 CE。
// persistFault：0 成功、1 抛 RT 带消息、2 抛 RT 空消息、3 抛 CE（进 Applied 的 localProjectionError）。
private data class RxnOp213b(
    val messageId: String = "m1",
    val emoji: String = "❤️",
    val owner: String = "u1",
)

private data class RxnCase213b(
    val messageId: String = "m1",
    val groupRevision: Long? = null,
    val initialReactions: List<MessageReaction> = emptyList(),
    val initialType: MessageType = MessageType.TEXT,
    val msgMissing: Boolean = false,
    val now: Long = 1000L,
    val sessionCurrent: Boolean = true,
    val enqueueFault: Int = 0,
    val persistFault: Int = 0,
    val ops: List<RxnOp213b> = emptyList(),
)

private fun rxnOracle213b(c: RxnCase213b): String {
    val effects = mutableListOf<String>()
    var current: Message? = if (c.msgMissing) {
        null
    } else {
        Message(
            id = c.messageId,
            chatId = "ch1",
            senderId = "s1",
            content = "hi",
            type = c.initialType,
            reactions = c.initialReactions,
        )
    }
    fun project(m: Message) {
        current = m
        effects += "PROJECT:" + msgEnc213b(m)
    }
    fun rollback(op: RxnOp213b, original: Message) {
        val cur = current?.takeUnless { it.type == MessageType.REVOKED } ?: return
        val originalActorReaction = original.reactions.lastOrNull { it.userId == op.owner }
        project(
            cur.copy(
                reactions = ReactionMutationPolicy.apply(
                    existing = cur.reactions,
                    actorUserId = op.owner,
                    emoji = originalActorReaction?.emoji,
                    reactedAt = originalActorReaction?.reactedAt ?: c.now,
                ),
            ),
        )
    }
    fun toggle(op: RxnOp213b) {
        val normalizedEmoji = op.emoji.trim()
        if (op.messageId.isBlank() || normalizedEmoji.isBlank() || op.owner.isBlank()) {
            effects += "OUT:Ignored"
            return
        }
        val original = if (op.messageId == current?.id) {
            current?.takeUnless { it.type == MessageType.REVOKED }
        } else {
            null
        } ?: run {
            effects += "OUT:Ignored"
            return
        }
        val actorChoice = normalizedEmoji.takeUnless { candidate ->
            original.reactions.any { it.userId == op.owner && it.emoji == candidate }
        }
        val optimistic = original.copy(
            reactions = ReactionMutationPolicy.apply(
                existing = original.reactions,
                actorUserId = op.owner,
                emoji = actorChoice,
                reactedAt = c.now,
            ),
        )
        project(optimistic)
        if (!c.sessionCurrent) {
            rollback(op, original)
            effects += "OUT:Failed:" + errEnc213b("IllegalArgumentException", "messaging_v2_owner_session_changed")
            return
        }
        effects += "CALL:enqueue:REACTION_SET:" + encStr213b(original.id) + ":" + opt213b(actorChoice) +
            ":rev:" + (c.groupRevision?.toString() ?: "~")
        when (c.enqueueFault) {
            1 -> {
                rollback(op, original)
                effects += "OUT:Failed:" + errEnc213b("RuntimeException", "boom")
                return
            }
            2 -> {
                rollback(op, original)
                effects += "OUT:Failed:" + errEnc213b("RuntimeException", null)
                return
            }
            3 -> {
                rollback(op, original)
                effects += "THROW:CancellationException"
                return
            }
            else -> {}
        }
        val projErr: Pair<String, String?>? = when (c.persistFault) {
            1 -> "RuntimeException" to "boom"
            2 -> "RuntimeException" to null
            3 -> "CancellationException" to "cancel-boom"
            else -> null
        }
        effects += "OUT:Applied:" + if (projErr == null) "~" else errEnc213b(projErr.first, projErr.second)
    }
    for (op in c.ops) {
        try {
            toggle(op)
        } catch (e: Exception) {
            effects += "THROW:" + e.javaClass.simpleName
        }
        effects += "FIN:" + msgEnc213b(current)
    }
    return effects.joinToString(",")
}

private fun outEnc213b(out: ConversationReactionOutcome): String = when (out) {
    is ConversationReactionOutcome.Ignored -> "Ignored"
    is ConversationReactionOutcome.Applied -> "Applied:" + if (out.localProjectionError == null) {
        "~"
    } else {
        errEnc213b(out.localProjectionError.javaClass.simpleName, out.localProjectionError.message)
    }
    is ConversationReactionOutcome.Failed -> "Failed:" + errEnc213b(out.error.javaClass.simpleName, out.error.message)
}

private fun rxnProd213b(c: RxnCase213b): String {
    val effects = mutableListOf<String>()
    var current: Message? = if (c.msgMissing) {
        null
    } else {
        Message(
            id = c.messageId,
            chatId = "ch1",
            senderId = "s1",
            content = "hi",
            type = c.initialType,
            reactions = c.initialReactions,
        )
    }
    val facade = MessagingV2MutationFacade(
        eventOutbox = MessagingV2EventOutbox { _, event, rev ->
            effects += "CALL:enqueue:" + event.action + ":" + encStr213b(event.targetMessageId) + ":" +
                opt213b(event.reactionEmoji) + ":rev:" + (rev?.toString() ?: "~")
            when (c.enqueueFault) {
                1 -> throw RuntimeException("boom")
                2 -> throw RuntimeException()
                3 -> throw CancellationException("cancel-boom")
            }
        },
        persistDeleted = {},
        persistRevoked = { _, _ -> },
        persistEdited = { null },
        persistReaction = { _, _, _, _ ->
            when (c.persistFault) {
                1 -> throw RuntimeException("boom")
                2 -> throw RuntimeException()
                3 -> throw CancellationException("cancel-boom")
            }
        },
        indexMessage = {},
        cleanupAttachment = {},
        refreshConversationPreview = {},
        isOwnerSessionCurrent = { c.sessionCurrent },
    )
    val coordinator = ConversationReactionCoordinator(
        facade = facade,
        clock = { c.now },
    )
    for (op in c.ops) {
        runBlocking {
            try {
                val out = coordinator.toggle(
                    messageId = op.messageId,
                    emoji = op.emoji,
                    ownerUserId = op.owner,
                    groupRevision = { c.groupRevision },
                    currentMessage = { id -> if (id == current?.id) current else null },
                    project = { m ->
                        current = m
                        effects += "PROJECT:" + msgEnc213b(m)
                    },
                )
                effects += "OUT:" + outEnc213b(out)
            } catch (e: CancellationException) {
                effects += "THROW:CancellationException"
            } catch (e: Exception) {
                effects += "THROW:" + e.javaClass.simpleName
            }
        }
        effects += "FIN:" + msgEnc213b(current)
    }
    return effects.joinToString(",")
}

private val RXN_EMOJIS213b = listOf("", " ", "❤️", "👍", "  ❤️  ", "\u00A0", "\u2000", "\u3000", "\uFEFF", "🔥", "❤️\u00A0", "x")
private val RXN_IDS213b = listOf("m1", "m2", "", " ", "m1")
private val RXN_OWNERS213b = listOf("u1", "u2", "", " ", "me")

private fun randomRxnReaction213b(r: Random): MessageReaction = MessageReaction(
    userId = RXN_OWNERS213b[r.nextInt(RXN_OWNERS213b.size)],
    emoji = listOf("❤️", "👍", "🔥", "x")[r.nextInt(4)],
    reactedAt = listOf(0L, 1L, 500L, 1000L)[r.nextInt(4)],
)

private fun randomRxnOp213b(r: Random): RxnOp213b = RxnOp213b(
    messageId = RXN_IDS213b[r.nextInt(RXN_IDS213b.size)],
    emoji = RXN_EMOJIS213b[r.nextInt(RXN_EMOJIS213b.size)],
    owner = RXN_OWNERS213b[r.nextInt(RXN_OWNERS213b.size)],
)

private fun randomRxnCase213b(r: Random): RxnCase213b = RxnCase213b(
    messageId = "m1",
    groupRevision = listOf<Long?>(null, 0L, 7L)[r.nextInt(3)],
    initialReactions = List(r.nextInt(0, 4)) { randomRxnReaction213b(r) },
    initialType = listOf(MessageType.TEXT, MessageType.TEXT, MessageType.REVOKED)[r.nextInt(3)],
    msgMissing = r.nextInt(10) == 0,
    now = listOf(0L, 1000L, 9999L)[r.nextInt(3)],
    sessionCurrent = r.nextInt(5) != 0,
    enqueueFault = r.nextInt(4),
    persistFault = r.nextInt(4),
    ops = List(r.nextInt(0, 7)) { randomRxnOp213b(r) },
)

private fun boundaryRxnCase213b(r: Random): RxnCase213b {
    val base = RxnCase213b(
        initialReactions = listOf(MessageReaction("u1", "❤️", 500L), MessageReaction("u2", "👍", 600L)),
    )
    return when (r.nextInt(28)) {
        0 -> base.copy(ops = listOf(RxnOp213b(emoji = "❤️")))
        1 -> base.copy(ops = listOf(RxnOp213b(emoji = "👍")))
        2 -> base.copy(ops = listOf(RxnOp213b(emoji = "🔥")))
        3 -> base.copy(ops = listOf(RxnOp213b(emoji = "")))
        4 -> base.copy(ops = listOf(RxnOp213b(emoji = " ")))
        5 -> base.copy(ops = listOf(RxnOp213b(emoji = "\u00A0")))
        6 -> base.copy(ops = listOf(RxnOp213b(emoji = "\u2000")))
        7 -> base.copy(ops = listOf(RxnOp213b(emoji = "\u3000")))
        8 -> base.copy(ops = listOf(RxnOp213b(emoji = "\uFEFF")))
        9 -> base.copy(ops = listOf(RxnOp213b(emoji = "  🔥  ")))
        10 -> base.copy(ops = listOf(RxnOp213b(messageId = "")))
        11 -> base.copy(ops = listOf(RxnOp213b(messageId = "m2")))
        12 -> base.copy(ops = listOf(RxnOp213b(owner = "")))
        13 -> base.copy(ops = listOf(RxnOp213b(owner = "u2")))
        14 -> base.copy(ops = listOf(RxnOp213b()), msgMissing = true)
        15 -> base.copy(ops = listOf(RxnOp213b()), initialType = MessageType.REVOKED)
        16 -> base.copy(ops = listOf(RxnOp213b()), sessionCurrent = false)
        17 -> base.copy(ops = listOf(RxnOp213b()), enqueueFault = 1)
        18 -> base.copy(ops = listOf(RxnOp213b()), enqueueFault = 2)
        19 -> base.copy(ops = listOf(RxnOp213b()), enqueueFault = 3)
        20 -> base.copy(ops = listOf(RxnOp213b()), persistFault = 1)
        21 -> base.copy(ops = listOf(RxnOp213b()), persistFault = 2)
        22 -> base.copy(ops = listOf(RxnOp213b()), persistFault = 3)
        23 -> base.copy(ops = listOf(RxnOp213b()), groupRevision = 7L)
        24 -> base.copy(ops = listOf(RxnOp213b(emoji = "🔥"), RxnOp213b(emoji = "🔥")))
        25 -> base.copy(ops = listOf(RxnOp213b(emoji = "🔥"), RxnOp213b(emoji = "❤️")))
        26 -> base.copy(ops = listOf(RxnOp213b()), initialReactions = emptyList())
        else -> base.copy(ops = listOf(RxnOp213b()), initialReactions = listOf(MessageReaction("u2", "👍", 600L)))
    }
}

// ---------- tests ----------

class ConversationReactionCoordinatorFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(213201)
        repeat(300) {
            val c = randomRxnCase213b(r)
            assertEquals(rxnOracle213b(c), rxnProd213b(c))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(213202)
        repeat(200) {
            val c = boundaryRxnCase213b(r)
            assertEquals(rxnOracle213b(c), rxnProd213b(c))
        }
    }

    @Test
    fun pinnedCases() {
        val base = RxnCase213b(
            initialReactions = listOf(MessageReaction("u1", "❤️", 500L), MessageReaction("u2", "👍", 600L)),
        )
        val cases = listOf(
            base.copy(ops = listOf(RxnOp213b(emoji = "❤️"))),
            base.copy(ops = listOf(RxnOp213b(emoji = "🔥"))),
            base.copy(ops = listOf(RxnOp213b(emoji = ""))),
            base.copy(ops = listOf(RxnOp213b(emoji = "\u00A0"))),
            base.copy(ops = listOf(RxnOp213b(emoji = "\u2000"))),
            base.copy(ops = listOf(RxnOp213b(emoji = "\uFEFF"))),
            base.copy(ops = listOf(RxnOp213b(messageId = ""))),
            base.copy(ops = listOf(RxnOp213b(owner = ""))),
            base.copy(ops = listOf(RxnOp213b()), msgMissing = true),
            base.copy(ops = listOf(RxnOp213b()), initialType = MessageType.REVOKED),
            base.copy(ops = listOf(RxnOp213b()), sessionCurrent = false),
            base.copy(ops = listOf(RxnOp213b()), enqueueFault = 1),
            base.copy(ops = listOf(RxnOp213b()), enqueueFault = 3),
            base.copy(ops = listOf(RxnOp213b()), persistFault = 1),
            base.copy(ops = listOf(RxnOp213b()), persistFault = 3),
            base.copy(ops = listOf(RxnOp213b(emoji = "🔥"), RxnOp213b(emoji = "🔥"))),
            base.copy(ops = listOf(RxnOp213b(emoji = "🔥"), RxnOp213b(emoji = "❤️"))),
            base.copy(ops = listOf(RxnOp213b()), initialReactions = emptyList()),
            base.copy(ops = listOf(RxnOp213b(emoji = "🔥"), RxnOp213b(emoji = "🔥"), RxnOp213b(emoji = "🔥"))),
            base.copy(ops = emptyList()),
        )
        for (c in cases) {
            assertEquals(rxnOracle213b(c), rxnProd213b(c))
        }
    }
}
