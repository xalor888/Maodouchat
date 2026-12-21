package com.maodouchat.ui.screen.chatdetail

import android.net.Uri
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.beginSend
import com.maodouchat.core.model.mergeMessageVersions
import com.maodouchat.domain.messaging.AttachmentIntent
import com.maodouchat.domain.messaging.AttachmentIntentController
import com.maodouchat.domain.messaging.AttachmentTransfer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatAttachmentSenderTest {

    private class FakeAttachmentIntentController(
        private val onSubmit: suspend (AttachmentIntent) -> Result<String>,
    ) : AttachmentIntentController {
        val submitted = mutableListOf<AttachmentIntent>()

        override suspend fun submit(intent: AttachmentIntent): Result<String> {
            submitted += intent
            return onSubmit(intent)
        }

        override fun observe(transferId: String): Flow<AttachmentTransfer> = emptyFlow()
        override suspend fun pause(transferId: String): Boolean = false
        override suspend fun resume(transferId: String): Boolean = false
        override suspend fun cancel(transferId: String): Boolean = false
    }

    private fun createSender(
        scope: CoroutineScope,
        uiState: MutableStateFlow<ChatDetailUiState>,
        controller: AttachmentIntentController,
        token: String = "tok",
        ownerUserId: String = "u1",
        preparationJobs: MutableMap<String, Job> = mutableMapOf(),
    ): ChatAttachmentSender = ChatAttachmentSender(
        scope = scope,
        activeChatId = { "c1" },
        ownerUserId = { ownerUserId },
        token = { token },
        mediaUploadEnabled = { true },
        currentState = uiState::value,
        updateState = uiState::update,
        mergeMessages = ::mergeMessageVersions,
        attachmentIntentController = controller,
        getMessageById = { null },
        persistMessage = {},
        resumeFileTransfer = {},
        preparationJobs = preparationJobs,
        currentSessionUserId = { ownerUserId },
        attachmentErrorText = { err, _ -> err.message ?: "failed" },
        text = { id, _ -> "res_$id" },
    )

    @Test
    fun `attachment succeeds while text send in flight keeps isSending true`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gate = CompletableDeferred<Result<String>>()
            val uiState = MutableStateFlow(
                ChatDetailUiState(chat = Chat(id = "c1", isGroup = false)).beginSend()
            )
            val jobs = mutableMapOf<String, Job>()
            val controller = FakeAttachmentIntentController { gate.await() }
            val sender = createSender(scope, uiState, controller, preparationJobs = jobs)

            sender.sendEncryptedAttachment(
                uri = Uri.parse("content://test/image.png"),
                type = MessageType.IMAGE,
                fixedMessageId = null,
                existingMessage = null,
                voiceDurationMs = null,
                viewOnce = false,
                spoilerMedia = false,
            )

            assertEquals(1, controller.submitted.size)
            assertEquals(2, uiState.value.pendingSendCount)
            assertTrue(uiState.value.isSending)

            val job = jobs.values.single()
            gate.complete(Result.success(controller.submitted.single().idempotencyKey))
            job.join()

            assertEquals(1, uiState.value.pendingSendCount)
            assertTrue(uiState.value.isSending)
            assertTrue(uiState.value.preparingAttachmentMessageIds.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `attachment failure while text send in flight keeps isSending true`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val uiState = MutableStateFlow(
                ChatDetailUiState(chat = Chat(id = "c1", isGroup = false)).beginSend()
            )
            val jobs = mutableMapOf<String, Job>()
            val controller = FakeAttachmentIntentController { Result.failure(IllegalStateException("boom")) }
            val sender = createSender(scope, uiState, controller, preparationJobs = jobs)

            sender.sendEncryptedAttachment(
                uri = Uri.parse("content://test/file.pdf"),
                type = MessageType.FILE,
                fixedMessageId = "m_fail_1",
                existingMessage = null,
                voiceDurationMs = null,
                viewOnce = false,
                spoilerMedia = false,
            )

            jobs["m_fail_1"]?.join()

            assertEquals(1, uiState.value.pendingSendCount)
            assertTrue(uiState.value.isSending)
            assertTrue(uiState.value.preparingAttachmentMessageIds.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `attachment cancellation does not double decrement pendingSendCount`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val uiState = MutableStateFlow(
                ChatDetailUiState(chat = Chat(id = "c1", isGroup = false)).beginSend()
            )
            val jobs = mutableMapOf<String, Job>()
            val controller = FakeAttachmentIntentController { Result.failure(CancellationException("cancel")) }
            val sender = createSender(scope, uiState, controller, preparationJobs = jobs)

            sender.sendEncryptedAttachment(
                uri = Uri.parse("content://test/cancel.png"),
                type = MessageType.IMAGE,
                fixedMessageId = "m_cancel_1",
                existingMessage = null,
                voiceDurationMs = null,
                viewOnce = false,
                spoilerMedia = false,
            )

            jobs["m_cancel_1"]?.join()

            assertEquals(1, uiState.value.pendingSendCount)
            assertTrue(uiState.value.isSending)
            assertTrue(uiState.value.preparingAttachmentMessageIds.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `session expired before beginSend does not decrement or clear isSending`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val uiState = MutableStateFlow(
                ChatDetailUiState(chat = Chat(id = "c1", isGroup = false)).beginSend()
            )
            val controller = FakeAttachmentIntentController { Result.success("unused") }
            val sender = createSender(scope, uiState, controller, token = "")

            sender.sendEncryptedAttachment(
                uri = Uri.parse("content://test/image.png"),
                type = MessageType.IMAGE,
                fixedMessageId = null,
                existingMessage = null,
                voiceDurationMs = null,
                viewOnce = false,
                spoilerMedia = false,
            )

            assertEquals(0, controller.submitted.size)
            assertEquals(1, uiState.value.pendingSendCount)
            assertTrue(uiState.value.isSending)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `unkeyed attachment blocked only while another attachment prepares`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gate = CompletableDeferred<Result<String>>()
            val uiState = MutableStateFlow(
                ChatDetailUiState(chat = Chat(id = "c1", isGroup = false))
            )
            val jobs = mutableMapOf<String, Job>()
            val controller = FakeAttachmentIntentController { gate.await() }
            val sender = createSender(scope, uiState, controller, preparationJobs = jobs)

            sender.sendEncryptedAttachment(
                uri = Uri.parse("content://test/1.png"),
                type = MessageType.IMAGE,
                fixedMessageId = null,
                existingMessage = null,
                voiceDurationMs = null,
                viewOnce = false,
                spoilerMedia = false,
            )
            // 第二次无 fixedMessageId 应被防重入闸门拦截
            sender.sendEncryptedAttachment(
                uri = Uri.parse("content://test/2.png"),
                type = MessageType.IMAGE,
                fixedMessageId = null,
                existingMessage = null,
                voiceDurationMs = null,
                viewOnce = false,
                spoilerMedia = false,
            )
            assertEquals(1, controller.submitted.size)
            assertEquals(1, uiState.value.pendingSendCount)

            // 指定 fixedMessageId 的批量/重试发送不受拦
            sender.sendEncryptedAttachment(
                uri = Uri.parse("content://test/3.png"),
                type = MessageType.IMAGE,
                fixedMessageId = "m_fixed_3",
                existingMessage = null,
                voiceDurationMs = null,
                viewOnce = false,
                spoilerMedia = false,
            )
            assertEquals(2, controller.submitted.size)
            assertEquals(2, uiState.value.pendingSendCount)

            val allJobs = jobs.values.toList()
            gate.complete(Result.success("ok"))
            allJobs.forEach { it.join() }

            assertEquals(0, uiState.value.pendingSendCount)
            assertFalse(uiState.value.isSending)
            assertTrue(uiState.value.preparingAttachmentMessageIds.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
