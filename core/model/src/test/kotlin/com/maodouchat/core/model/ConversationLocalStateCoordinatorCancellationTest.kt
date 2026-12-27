package com.maodouchat.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConversationLocalStateCoordinatorCancellationTest {

    private val session = ConversationLocalCleanupSession(ownerUserId = "alice", generation = 1L)

    @Test
    fun `cancellation exception is rethrown and stops remaining cleanup steps`() = runTest {
        val calls = mutableListOf<String>()
        val backend = FakeBackend(calls) { step ->
            if (step == "cancelAttachments") throw CancellationException("cancelled")
        }
        val coordinator = ConversationLocalStateCoordinator({ session }, backend)

        assertFailsWith<CancellationException> {
            coordinator.cleanup(
                chatId = "chat-1",
                expectedSession = session,
                mode = ConversationLocalCleanupMode.DELETE_CONVERSATION,
            )
        }

        assertEquals(listOf("messageIds", "tombstoneMessages", "cancelAttachments"), calls)
    }

    @Test
    fun `non-cancellation exception stays isolated while remaining steps continue`() = runTest {
        val calls = mutableListOf<String>()
        val backend = FakeBackend(calls) { step ->
            if (step == "cancelAttachments") throw IllegalStateException("disk busy")
        }
        val coordinator = ConversationLocalStateCoordinator({ session }, backend)

        val report = coordinator.cleanup(
            chatId = "chat-1",
            expectedSession = session,
            mode = ConversationLocalCleanupMode.CLEAR_HISTORY,
        )

        assertTrue(report.completed)
        assertEquals(listOf(ConversationLocalCleanupStep.CANCEL_ATTACHMENTS), report.failures.map { it.step })
        assertTrue("deleteMessages" in calls)
        assertTrue("resetConversationPreview" in calls)
    }

    @Test
    fun `session change stops remaining cleanup steps without reporting failure`() = runTest {
        var current: ConversationLocalCleanupSession? = session
        val calls = mutableListOf<String>()
        val backend = FakeBackend(calls) { step ->
            if (step == "tombstoneMessages") {
                current = ConversationLocalCleanupSession(ownerUserId = "bob", generation = 2L)
            }
        }
        val coordinator = ConversationLocalStateCoordinator({ current }, backend)

        val report = coordinator.cleanup(
            chatId = "chat-1",
            expectedSession = session,
            mode = ConversationLocalCleanupMode.DELETE_CONVERSATION,
        )

        assertTrue(report.sessionChanged)
        assertFalse(report.completed)
        assertTrue(report.failures.isEmpty())
        assertEquals(listOf("messageIds", "tombstoneMessages"), calls)
    }

    private class FakeBackend(
        private val calls: MutableList<String>,
        private val hook: (String) -> Unit = {},
    ) : ConversationLocalStateBackend {
        private fun record(step: String) {
            calls += step
            hook(step)
        }

        override suspend fun messageIds(chatId: String): List<String> {
            record("messageIds")
            return listOf("m1")
        }

        override suspend fun tombstoneMessages(ownerUserId: String, chatId: String) = record("tombstoneMessages")
        override suspend fun cancelAttachments(chatId: String) = record("cancelAttachments")
        override suspend fun cancelScheduledMessages(ownerUserId: String, chatId: String) = record("cancelScheduledMessages")
        override suspend fun cancelReminders(ownerUserId: String, chatId: String) = record("cancelReminders")
        override suspend fun deleteAiTasks(chatId: String) = record("deleteAiTasks")
        override suspend fun deleteAiOperations(ownerUserId: String, chatId: String) = record("deleteAiOperations")
        override suspend fun deleteAiSummaries(chatId: String) = record("deleteAiSummaries")
        override suspend fun deleteDraft(ownerUserId: String, chatId: String) = record("deleteDraft")
        override suspend fun deleteLock(chatId: String) = record("deleteLock")
        override suspend fun clearLockSession(chatId: String) = record("clearLockSession")
        override suspend fun deleteSecretTtl(chatId: String) = record("deleteSecretTtl")
        override suspend fun deactivateSecretSession(chatId: String) = record("deactivateSecretSession")
        override suspend fun deleteSenderKeyRetry(ownerUserId: String, chatId: String) = record("deleteSenderKeyRetry")
        override suspend fun invalidateSenderKey(chatId: String) = record("invalidateSenderKey")
        override suspend fun clearMessagingV2State(
            session: ConversationLocalCleanupSession,
            chatId: String,
            serverParticipantStateDeleted: Boolean,
        ) = record("clearMessagingV2State")

        override suspend fun clearAttachmentWire(ownerUserId: String, chatId: String) = record("clearAttachmentWire")
        override suspend fun deleteMedia(messageId: String) = record("deleteMedia")
        override suspend fun deleteSearchIndex(chatId: String) = record("deleteSearchIndex")
        override suspend fun clearSyncCursors(chatId: String) = record("clearSyncCursors")
        override suspend fun removeNotificationItems(chatId: String) = record("removeNotificationItems")
        override suspend fun cancelMessageNotification(chatId: String) = record("cancelMessageNotification")
        override suspend fun cancelAiReminders(chatId: String) = record("cancelAiReminders")
        override suspend fun deleteMessages(chatId: String) = record("deleteMessages")
        override suspend fun resetConversationPreview(chatId: String) = record("resetConversationPreview")
        override suspend fun deleteConversation(chatId: String) = record("deleteConversation")
    }
}
