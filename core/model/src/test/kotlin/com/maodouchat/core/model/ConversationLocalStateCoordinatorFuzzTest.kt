package com.maodouchat.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

// UTF-16 码元 hex 编码：串里出现分隔符也不怕。
private fun encStr214a(s: String): String {
    val out = StringBuilder()
    for (ch in s) out.append("%04x".format(ch.code))
    return out.toString()
}

private fun bit214a(b: Boolean): String = if (b) "1" else "0"

private data class ClsCase214a(
    val mode: ConversationLocalCleanupMode,
    val chatId: String = "chat-1",
    val owner: String = "alice",
    val generation: Long = 1L,
    val messageIds: List<String> = emptyList(),
    // 失败注入：0 正常，1 抛 IllegalStateException，2 抛 CancellationException。
    val fail: Map<ConversationLocalCleanupStep, Int> = emptyMap(),
    // 会话在第几次 currentSession() 调用后翻转；-1 表示从不翻转。
    val flipAfterCalls: Int = -1,
)

private fun clsOracle214a(c: ClsCase214a): String {
    if (c.chatId.isBlank()) return "REQ:conversation_cleanup_chat_missing"
    if (c.owner.isBlank()) return "REQ:conversation_cleanup_owner_missing"
    val effects = mutableListOf<String>()
    val failures = mutableListOf<String>()
    var calls = 0
    var changed = false
    var cached = emptyList<String>()
    fun hit(step: ConversationLocalCleanupStep) {
        effects += step.name
        when (c.fail[step]) {
            1 -> throw IllegalStateException("boom-${step.name}")
            2 -> throw CancellationException("cancelled-${step.name}")
        }
    }
    fun step(step: ConversationLocalCleanupStep, run: () -> Unit) {
        if (changed) return
        calls += 1
        if (c.flipAfterCalls >= 0 && calls > c.flipAfterCalls) {
            changed = true
            return
        }
        try {
            run()
        } catch (error: Exception) {
            failures += step.name + ":" + (error.message ?: "?")
        }
    }
    val delete = c.mode == ConversationLocalCleanupMode.DELETE_CONVERSATION
    step(ConversationLocalCleanupStep.CAPTURE_MESSAGE_IDS) {
        hit(ConversationLocalCleanupStep.CAPTURE_MESSAGE_IDS)
        effects += "IDS:" + c.messageIds.joinToString(",") { encStr214a(it) }
        cached = c.messageIds
    }
    step(ConversationLocalCleanupStep.TOMBSTONE_MESSAGES) {
        hit(ConversationLocalCleanupStep.TOMBSTONE_MESSAGES)
    }
    step(ConversationLocalCleanupStep.CANCEL_ATTACHMENTS) {
        hit(ConversationLocalCleanupStep.CANCEL_ATTACHMENTS)
    }
    step(ConversationLocalCleanupStep.CANCEL_SCHEDULED_MESSAGES) {
        hit(ConversationLocalCleanupStep.CANCEL_SCHEDULED_MESSAGES)
    }
    if (delete) {
        step(ConversationLocalCleanupStep.CANCEL_REMINDERS) {
            hit(ConversationLocalCleanupStep.CANCEL_REMINDERS)
        }
        step(ConversationLocalCleanupStep.DELETE_AI_TASKS) {
            hit(ConversationLocalCleanupStep.DELETE_AI_TASKS)
        }
        step(ConversationLocalCleanupStep.DELETE_AI_OPERATIONS) {
            hit(ConversationLocalCleanupStep.DELETE_AI_OPERATIONS)
        }
        step(ConversationLocalCleanupStep.DELETE_AI_SUMMARIES) {
            hit(ConversationLocalCleanupStep.DELETE_AI_SUMMARIES)
        }
        step(ConversationLocalCleanupStep.DELETE_DRAFT) {
            hit(ConversationLocalCleanupStep.DELETE_DRAFT)
        }
    }
    if (c.mode != ConversationLocalCleanupMode.CLEAR_HISTORY) {
        step(ConversationLocalCleanupStep.DELETE_LOCK) {
            hit(ConversationLocalCleanupStep.DELETE_LOCK)
        }
        step(ConversationLocalCleanupStep.CLEAR_LOCK_SESSION) {
            hit(ConversationLocalCleanupStep.CLEAR_LOCK_SESSION)
        }
    }
    if (delete) {
        step(ConversationLocalCleanupStep.DELETE_SECRET_TTL) {
            hit(ConversationLocalCleanupStep.DELETE_SECRET_TTL)
        }
        step(ConversationLocalCleanupStep.DEACTIVATE_SECRET_SESSION) {
            hit(ConversationLocalCleanupStep.DEACTIVATE_SECRET_SESSION)
        }
        step(ConversationLocalCleanupStep.DELETE_SENDER_KEY_RETRY) {
            hit(ConversationLocalCleanupStep.DELETE_SENDER_KEY_RETRY)
        }
        step(ConversationLocalCleanupStep.INVALIDATE_SENDER_KEY) {
            hit(ConversationLocalCleanupStep.INVALIDATE_SENDER_KEY)
        }
    }
    step(ConversationLocalCleanupStep.CLEAR_MESSAGING_V2_STATE) {
        hit(ConversationLocalCleanupStep.CLEAR_MESSAGING_V2_STATE)
        effects += "V2:" + bit214a(delete)
    }
    step(ConversationLocalCleanupStep.CLEAR_ATTACHMENT_WIRE) {
        hit(ConversationLocalCleanupStep.CLEAR_ATTACHMENT_WIRE)
    }
    for (id in cached) {
        step(ConversationLocalCleanupStep.DELETE_MEDIA) {
            hit(ConversationLocalCleanupStep.DELETE_MEDIA)
            effects += "MEDIA:" + encStr214a(id)
        }
    }
    step(ConversationLocalCleanupStep.DELETE_SEARCH_INDEX) {
        hit(ConversationLocalCleanupStep.DELETE_SEARCH_INDEX)
    }
    if (delete) {
        step(ConversationLocalCleanupStep.CLEAR_SYNC_CURSORS) {
            hit(ConversationLocalCleanupStep.CLEAR_SYNC_CURSORS)
        }
    }
    step(ConversationLocalCleanupStep.REMOVE_NOTIFICATION_ITEMS) {
        hit(ConversationLocalCleanupStep.REMOVE_NOTIFICATION_ITEMS)
    }
    step(ConversationLocalCleanupStep.CANCEL_MESSAGE_NOTIFICATION) {
        hit(ConversationLocalCleanupStep.CANCEL_MESSAGE_NOTIFICATION)
    }
    if (delete) {
        step(ConversationLocalCleanupStep.CANCEL_AI_REMINDERS) {
            hit(ConversationLocalCleanupStep.CANCEL_AI_REMINDERS)
        }
    }
    step(ConversationLocalCleanupStep.DELETE_MESSAGES) {
        hit(ConversationLocalCleanupStep.DELETE_MESSAGES)
    }
    if (delete) {
        step(ConversationLocalCleanupStep.DELETE_CONVERSATION) {
            hit(ConversationLocalCleanupStep.DELETE_CONVERSATION)
        }
    } else {
        step(ConversationLocalCleanupStep.RESET_CONVERSATION_PREVIEW) {
            hit(ConversationLocalCleanupStep.RESET_CONVERSATION_PREVIEW)
        }
    }
    return "R:" + bit214a(changed) + ";F:" + failures.joinToString(",") +
        ";E:" + effects.joinToString(",")
}

private class FakeBackend214a(
    private val c: ClsCase214a,
    private val effects: MutableList<String>,
) : ConversationLocalStateBackend {
    private fun hit(step: ConversationLocalCleanupStep) {
        effects += step.name
        when (c.fail[step]) {
            1 -> throw IllegalStateException("boom-${step.name}")
            2 -> throw CancellationException("cancelled-${step.name}")
        }
    }

    override suspend fun messageIds(chatId: String): List<String> {
        hit(ConversationLocalCleanupStep.CAPTURE_MESSAGE_IDS)
        effects += "IDS:" + c.messageIds.joinToString(",") { encStr214a(it) }
        return c.messageIds
    }

    override suspend fun tombstoneMessages(ownerUserId: String, chatId: String) {
        hit(ConversationLocalCleanupStep.TOMBSTONE_MESSAGES)
    }

    override suspend fun cancelAttachments(chatId: String) {
        hit(ConversationLocalCleanupStep.CANCEL_ATTACHMENTS)
    }

    override suspend fun cancelScheduledMessages(ownerUserId: String, chatId: String) {
        hit(ConversationLocalCleanupStep.CANCEL_SCHEDULED_MESSAGES)
    }

    override suspend fun cancelReminders(ownerUserId: String, chatId: String) {
        hit(ConversationLocalCleanupStep.CANCEL_REMINDERS)
    }

    override suspend fun deleteAiTasks(chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_AI_TASKS)
    }

    override suspend fun deleteAiOperations(ownerUserId: String, chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_AI_OPERATIONS)
    }

    override suspend fun deleteAiSummaries(chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_AI_SUMMARIES)
    }

    override suspend fun deleteDraft(ownerUserId: String, chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_DRAFT)
    }

    override suspend fun deleteLock(chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_LOCK)
    }

    override suspend fun clearLockSession(chatId: String) {
        hit(ConversationLocalCleanupStep.CLEAR_LOCK_SESSION)
    }

    override suspend fun deleteSecretTtl(chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_SECRET_TTL)
    }

    override suspend fun deactivateSecretSession(chatId: String) {
        hit(ConversationLocalCleanupStep.DEACTIVATE_SECRET_SESSION)
    }

    override suspend fun deleteSenderKeyRetry(ownerUserId: String, chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_SENDER_KEY_RETRY)
    }

    override suspend fun invalidateSenderKey(chatId: String) {
        hit(ConversationLocalCleanupStep.INVALIDATE_SENDER_KEY)
    }

    override suspend fun clearMessagingV2State(
        session: ConversationLocalCleanupSession,
        chatId: String,
        serverParticipantStateDeleted: Boolean,
    ) {
        hit(ConversationLocalCleanupStep.CLEAR_MESSAGING_V2_STATE)
        effects += "V2:" + bit214a(serverParticipantStateDeleted)
    }

    override suspend fun clearAttachmentWire(ownerUserId: String, chatId: String) {
        hit(ConversationLocalCleanupStep.CLEAR_ATTACHMENT_WIRE)
    }

    override suspend fun deleteMedia(messageId: String) {
        hit(ConversationLocalCleanupStep.DELETE_MEDIA)
        effects += "MEDIA:" + encStr214a(messageId)
    }

    override suspend fun deleteSearchIndex(chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_SEARCH_INDEX)
    }

    override suspend fun clearSyncCursors(chatId: String) {
        hit(ConversationLocalCleanupStep.CLEAR_SYNC_CURSORS)
    }

    override suspend fun removeNotificationItems(chatId: String) {
        hit(ConversationLocalCleanupStep.REMOVE_NOTIFICATION_ITEMS)
    }

    override suspend fun cancelMessageNotification(chatId: String) {
        hit(ConversationLocalCleanupStep.CANCEL_MESSAGE_NOTIFICATION)
    }

    override suspend fun cancelAiReminders(chatId: String) {
        hit(ConversationLocalCleanupStep.CANCEL_AI_REMINDERS)
    }

    override suspend fun deleteMessages(chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_MESSAGES)
    }

    override suspend fun resetConversationPreview(chatId: String) {
        hit(ConversationLocalCleanupStep.RESET_CONVERSATION_PREVIEW)
    }

    override suspend fun deleteConversation(chatId: String) {
        hit(ConversationLocalCleanupStep.DELETE_CONVERSATION)
    }
}

private suspend fun clsProd214a(c: ClsCase214a): String {
    val effects = mutableListOf<String>()
    val expected = ConversationLocalCleanupSession(c.owner, c.generation)
    val flipped = expected.copy(generation = c.generation + 1)
    var calls = 0
    val coordinator = ConversationLocalStateCoordinator(
        currentSession = {
            calls += 1
            if (c.flipAfterCalls >= 0 && calls > c.flipAfterCalls) flipped else expected
        },
        backend = FakeBackend214a(c, effects),
    )
    val report = try {
        coordinator.cleanup(c.chatId, expected, c.mode)
    } catch (error: IllegalArgumentException) {
        return "REQ:" + (error.message ?: "?")
    } catch (error: Exception) {
        return "EX:" + (error.message ?: "?")
    }
    val failures = report.failures.joinToString(",") { it.step.name + ":" + (it.error.message ?: "?") }
    return "R:" + bit214a(report.sessionChanged) + ";F:" + failures +
        ";E:" + effects.joinToString(",")
}

private val CLS_CHAT_IDS214a = listOf("", " ", "chat-1", "chat-2", " chat-1 ")
private val CLS_OWNERS214a = listOf("", " ", "alice", " alice ")
private val CLS_MSG_IDS214a = listOf("m1", "m2", "m3")

private fun randomClsCase214a(r: Random): ClsCase214a {
    val fail = ConversationLocalCleanupStep.entries
        .associateWith { if (r.nextInt(16) < 2) r.nextInt(1, 3) else 0 }
        .filterValues { it != 0 }
    return ClsCase214a(
        mode = ConversationLocalCleanupMode.entries[r.nextInt(3)],
        chatId = CLS_CHAT_IDS214a[r.nextInt(CLS_CHAT_IDS214a.size)],
        owner = CLS_OWNERS214a[r.nextInt(CLS_OWNERS214a.size)],
        generation = r.nextInt(0, 3).toLong(),
        messageIds = List(r.nextInt(0, 5)) { CLS_MSG_IDS214a[r.nextInt(CLS_MSG_IDS214a.size)] },
        fail = fail,
        flipAfterCalls = if (r.nextInt(5) == 0) r.nextInt(0, 28) else -1,
    )
}

private fun boundaryClsCase214a(r: Random): ClsCase214a {
    val base = ClsCase214a(
        mode = ConversationLocalCleanupMode.DELETE_CONVERSATION,
        messageIds = listOf("m1", "m2"),
    )
    return when (r.nextInt(24)) {
        0 -> base.copy(chatId = "")
        1 -> base.copy(chatId = " ")
        2 -> base.copy(owner = "")
        3 -> base.copy(owner = " ")
        4 -> base.copy(mode = ConversationLocalCleanupMode.CLEAR_HISTORY)
        5 -> base.copy(mode = ConversationLocalCleanupMode.CLEAR_HISTORY_AND_LOCK)
        6 -> base.copy(mode = ConversationLocalCleanupMode.DELETE_CONVERSATION, messageIds = emptyList())
        7 -> base.copy(flipAfterCalls = 0)
        8 -> base.copy(flipAfterCalls = 1)
        9 -> base.copy(flipAfterCalls = 5)
        10 -> base.copy(flipAfterCalls = 26)
        11 -> base.copy(flipAfterCalls = 27)
        12 -> base.copy(fail = mapOf(ConversationLocalCleanupStep.CAPTURE_MESSAGE_IDS to 1))
        13 -> base.copy(fail = mapOf(ConversationLocalCleanupStep.CAPTURE_MESSAGE_IDS to 2))
        14 -> base.copy(fail = mapOf(ConversationLocalCleanupStep.DELETE_MEDIA to 1))
        15 -> base.copy(fail = mapOf(ConversationLocalCleanupStep.DELETE_MEDIA to 2))
        16 -> base.copy(fail = mapOf(ConversationLocalCleanupStep.DELETE_CONVERSATION to 1))
        17 -> base.copy(fail = mapOf(ConversationLocalCleanupStep.CLEAR_MESSAGING_V2_STATE to 2))
        18 -> base.copy(
            fail = ConversationLocalCleanupStep.entries.associateWith { 1 },
        )
        19 -> base.copy(
            fail = ConversationLocalCleanupStep.entries.associateWith { 2 },
        )
        20 -> base.copy(messageIds = listOf("m1", "m1", "m2"))
        21 -> base.copy(flipAfterCalls = 4, fail = mapOf(ConversationLocalCleanupStep.TOMBSTONE_MESSAGES to 1))
        22 -> base.copy(mode = ConversationLocalCleanupMode.CLEAR_HISTORY_AND_LOCK, messageIds = listOf("m1"))
        else -> base.copy(mode = ConversationLocalCleanupMode.CLEAR_HISTORY, flipAfterCalls = 3)
    }
}

// ---------- tests ----------

class ConversationLocalStateCoordinatorFuzzTest {

    @Test
    fun randomCases() = runTest {
        val r = Random(214101)
        repeat(300) {
            val c = randomClsCase214a(r)
            assertEquals(clsOracle214a(c), clsProd214a(c))
        }
    }

    @Test
    fun boundaryCases() = runTest {
        val r = Random(214102)
        repeat(200) {
            val c = boundaryClsCase214a(r)
            assertEquals(clsOracle214a(c), clsProd214a(c))
        }
    }

    @Test
    fun pinnedCases() = runTest {
        val allFail = ConversationLocalCleanupStep.entries.associateWith { 1 }
        val cases = listOf(
            ClsCase214a(mode = ConversationLocalCleanupMode.CLEAR_HISTORY),
            ClsCase214a(mode = ConversationLocalCleanupMode.CLEAR_HISTORY_AND_LOCK),
            ClsCase214a(mode = ConversationLocalCleanupMode.DELETE_CONVERSATION),
            ClsCase214a(mode = ConversationLocalCleanupMode.DELETE_CONVERSATION, messageIds = listOf("m1")),
            ClsCase214a(mode = ConversationLocalCleanupMode.DELETE_CONVERSATION, messageIds = listOf("m1", "m1")),
            ClsCase214a(mode = ConversationLocalCleanupMode.DELETE_CONVERSATION, chatId = ""),
            ClsCase214a(mode = ConversationLocalCleanupMode.DELETE_CONVERSATION, owner = " "),
            ClsCase214a(mode = ConversationLocalCleanupMode.DELETE_CONVERSATION, flipAfterCalls = 0),
            ClsCase214a(
                mode = ConversationLocalCleanupMode.DELETE_CONVERSATION,
                flipAfterCalls = 4,
                messageIds = listOf("m1", "m2"),
            ),
            ClsCase214a(
                mode = ConversationLocalCleanupMode.DELETE_CONVERSATION,
                fail = mapOf(ConversationLocalCleanupStep.CANCEL_ATTACHMENTS to 2),
                messageIds = listOf("m1"),
            ),
            ClsCase214a(mode = ConversationLocalCleanupMode.DELETE_CONVERSATION, fail = allFail),
            ClsCase214a(
                mode = ConversationLocalCleanupMode.CLEAR_HISTORY,
                fail = mapOf(ConversationLocalCleanupStep.DELETE_MESSAGES to 1),
            ),
            ClsCase214a(mode = ConversationLocalCleanupMode.CLEAR_HISTORY_AND_LOCK, flipAfterCalls = 6),
            ClsCase214a(mode = ConversationLocalCleanupMode.DELETE_CONVERSATION, generation = 0L),
        )
        for (c in cases) {
            assertEquals(clsOracle214a(c), clsProd214a(c))
        }
    }
}
