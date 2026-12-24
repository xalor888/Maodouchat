package com.maodouchat.quickreply

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.RemoteInput
import com.maodouchat.MaodouchatApp
import com.maodouchat.conversation.ConversationReadReceiptCoordinator
import com.maodouchat.domain.conversation.NotificationIntentPolicy
import com.maodouchat.domain.messaging.QuickReplyRequest
import com.maodouchat.domain.messaging.QuickReplyUseCase
import com.maodouchat.domain.messaging.SyncVerdict
import com.maodouchat.network.TokenManager
import com.maodouchat.notification.NotificationIntents
import com.maodouchat.security.SecureSessionManager

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationQuickReplyReceiverTest {

    private val context = mockk<Context>(relaxed = true)
    private val app = mockk<MaodouchatApp>(relaxed = true)
    private val tokenManager = mockk<TokenManager>()
    private val coordinator = mockk<ConversationReadReceiptCoordinator>(relaxed = true)
    private val quickReplyUseCase = mockk<QuickReplyUseCase>(relaxed = true)

    private val receiver = NotificationQuickReplyReceiver()

    /** 与 setUp 里 prefs 桩一致的固定 token。 */
    private val UNIT_TOKEN = "unit-test-token"

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkStatic(android.util.Log::class)
        every { android.util.Log.w(any(), any<String>()) } returns 0
        mockkStatic(android.os.Process::class)
        every { android.os.Process.myUid() } returns 10_000

        mockkObject(NotificationIntentPolicy)
        mockkObject(SecureSessionManager)
        mockkObject(QuickReplyPolicy)
        mockkObject(TokenManager.Companion)

        every { TokenManager.getInstance(any()) } returns tokenManager
        every { tokenManager.getUserId() } returns "user-1"
        every { SecureSessionManager.isPurgeInProgress() } returns false
        every { NotificationIntentPolicy.belongsToCurrentAccount(any(), any(), any()) } returns true
        every { context.applicationContext } returns app
        // InternalIntentToken 的凭据来自私有 prefs；这里把 prefs 固定成同一个值，
        // 否则 relaxed mock 的 getString 恒 null → 每次调用都新生成 UUID → 永远不匹配。
        val prefs = mockk<android.content.SharedPreferences>(relaxed = true)
        every { prefs.getString(any(), any()) } returns UNIT_TOKEN
        every { app.getSharedPreferences(any(), any()) } returns prefs

        every { app.applicationScope } returns CoroutineScope(Dispatchers.Unconfined)
        every { app.conversationReadReceiptCoordinator } returns coordinator
        every { app.quickReplyUseCase } returns quickReplyUseCase

        coEvery { coordinator.markRead(any(), any()) } returns Result.success(Unit)
        coEvery { quickReplyUseCase.reply(any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    private fun createMockIntent(
        actionName: String?,
        chatId: String? = null,
        ownerUserId: String? = null,
    ): Intent {
        val intent = mockk<Intent>()
        every { intent.action } returns actionName
        every { intent.getStringExtra(NotificationQuickReplyReceiver.EXTRA_CHAT_ID) } returns chatId
        every { intent.getStringExtra(NotificationIntents.EXTRA_NOTIFICATION_OWNER_USER_ID) } returns ownerUserId
        every { intent.getStringExtra(com.maodouchat.security.InternalIntentToken.EXTRA) } returns UNIT_TOKEN
        return intent
    }

    @Test
    fun `ignores unknown action`() {
        val intent = createMockIntent("UNKNOWN_ACTION")
        receiver.onReceive(context, intent)

        coVerify(exactly = 0) { coordinator.markRead(any(), any()) }
        coVerify(exactly = 0) { quickReplyUseCase.reply(any()) }
    }

    @Test
    fun `ignores mismatched account`() {
        every {
            NotificationIntentPolicy.belongsToCurrentAccount("other-user", "user-1", false)
        } returns false

        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_MARK_READ,
            chatId = "chat-1",
            ownerUserId = "other-user",
        )

        receiver.onReceive(context, intent)

        coVerify(exactly = 0) { coordinator.markRead(any(), any()) }
    }

    @Test
    fun `action mark read delegates to coordinator`() {
        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_MARK_READ,
            chatId = "chat-1",
            ownerUserId = "user-1",
        )

        receiver.onReceive(context, intent)

        coVerify(exactly = 1) { coordinator.markRead("chat-1", "user-1") }
    }

    @Test
    fun `invalid sent uid still handles mark read`() {
        val spiedReceiver = spyk(NotificationQuickReplyReceiver())
        every { spiedReceiver.getSentFromUid() } returns -1

        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_MARK_READ,
            chatId = "chat-1",
            ownerUserId = "user-1",
        )

        spiedReceiver.onReceive(context, intent)

        coVerify(exactly = 1) { coordinator.markRead("chat-1", "user-1") }
    }

    @Test
    fun `invalid sent uid still handles reply`() {
        mockkStatic(RemoteInput::class)
        val bundle = mockk<Bundle>()
        every { bundle.getCharSequence(NotificationQuickReplyReceiver.KEY_TEXT_REPLY) } returns "hello"
        every { RemoteInput.getResultsFromIntent(any()) } returns bundle
        every {
            QuickReplyPolicy.canAttemptReply(context, "chat-1", "hello")
        } returns SyncVerdict.Allowed(text = "hello", ownerUserId = "user-1")
        every { QuickReplyPolicy.dedupeKey("user-1", "chat-1", "hello") } returns "k-123"

        val spiedReceiver = spyk(NotificationQuickReplyReceiver())
        every { spiedReceiver.getSentFromUid() } returns -1
        every { spiedReceiver.goAsync() } returns mockk(relaxed = true)

        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_REPLY,
            chatId = "chat-1",
            ownerUserId = "user-1",
        )

        spiedReceiver.onReceive(context, intent)

        coVerify(exactly = 1) { quickReplyUseCase.reply(any()) }
    }

    @Test
    fun `foreign sent uid is still rejected`() {
        val spiedReceiver = spyk(NotificationQuickReplyReceiver())
        every { spiedReceiver.getSentFromUid() } returns 20_000

        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_MARK_READ,
            chatId = "chat-1",
            ownerUserId = "user-1",
        )

        spiedReceiver.onReceive(context, intent)

        coVerify(exactly = 0) { coordinator.markRead(any(), any()) }
    }

    @Test
    fun `pending result is finished after successful reply`() {
        mockkStatic(RemoteInput::class)
        val bundle = mockk<Bundle>()
        every { bundle.getCharSequence(NotificationQuickReplyReceiver.KEY_TEXT_REPLY) } returns "hello"
        every { RemoteInput.getResultsFromIntent(any()) } returns bundle
        every {
            QuickReplyPolicy.canAttemptReply(context, "chat-1", "hello")
        } returns SyncVerdict.Allowed(text = "hello", ownerUserId = "user-1")
        every { QuickReplyPolicy.dedupeKey("user-1", "chat-1", "hello") } returns "k-123"

        val pendingResult = mockk<BroadcastReceiver.PendingResult>(relaxed = true)
        val spiedReceiver = spyk(NotificationQuickReplyReceiver())
        every { spiedReceiver.goAsync() } returns pendingResult

        spiedReceiver.onReceive(
            context,
            createMockIntent(
                actionName = NotificationQuickReplyReceiver.ACTION_REPLY,
                chatId = "chat-1",
                ownerUserId = "user-1",
            ),
        )

        verify(exactly = 1) { spiedReceiver.goAsync() }
        verify(exactly = 1) { pendingResult.finish() }
    }

    @Test
    fun `pending result is finished after reply failure`() {
        mockkStatic(RemoteInput::class)
        val bundle = mockk<Bundle>()
        every { bundle.getCharSequence(NotificationQuickReplyReceiver.KEY_TEXT_REPLY) } returns "hello"
        every { RemoteInput.getResultsFromIntent(any()) } returns bundle
        every {
            QuickReplyPolicy.canAttemptReply(context, "chat-1", "hello")
        } returns SyncVerdict.Allowed(text = "hello", ownerUserId = "user-1")
        every { QuickReplyPolicy.dedupeKey("user-1", "chat-1", "hello") } returns "k-123"
        coEvery {
            quickReplyUseCase.reply(any())
        } returns Result.failure(RuntimeException("boom"))

        val pendingResult = mockk<BroadcastReceiver.PendingResult>(relaxed = true)
        val spiedReceiver = spyk(NotificationQuickReplyReceiver())
        every { spiedReceiver.goAsync() } returns pendingResult

        spiedReceiver.onReceive(
            context,
            createMockIntent(
                actionName = NotificationQuickReplyReceiver.ACTION_REPLY,
                chatId = "chat-1",
                ownerUserId = "user-1",
            ),
        )

        verify(exactly = 1) { spiedReceiver.goAsync() }
        verify(exactly = 1) { pendingResult.finish() }
    }

    @Test
    fun `action reply with rejected gate does not forward to use case`() {
        mockkStatic(RemoteInput::class)
        val bundle = mockk<Bundle>()
        every { bundle.getCharSequence(NotificationQuickReplyReceiver.KEY_TEXT_REPLY) } returns "hello"
        every { RemoteInput.getResultsFromIntent(any()) } returns bundle
        every { QuickReplyPolicy.canAttemptReply(any(), any(), any()) } returns SyncVerdict.Rejected("disabled")

        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_REPLY,
            chatId = "chat-1",
            ownerUserId = "user-1",
        )

        receiver.onReceive(context, intent)

        coVerify(exactly = 0) { quickReplyUseCase.reply(any()) }
    }

    @Test
    fun `action reply with allowed verdict delegates to quick reply use case`() {
        mockkStatic(RemoteInput::class)
        val bundle = mockk<Bundle>()
        every { bundle.getCharSequence(NotificationQuickReplyReceiver.KEY_TEXT_REPLY) } returns "hello"
        every { RemoteInput.getResultsFromIntent(any()) } returns bundle
        every {
            QuickReplyPolicy.canAttemptReply(context, "chat-1", "hello")
        } returns SyncVerdict.Allowed(text = "hello", ownerUserId = "user-1")
        every { QuickReplyPolicy.dedupeKey("user-1", "chat-1", "hello") } returns "k-123"

        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_REPLY,
            chatId = "chat-1",
            ownerUserId = "user-1",
        )

        receiver.onReceive(context, intent)

        coVerify(exactly = 1) {
            quickReplyUseCase.reply(
                QuickReplyRequest(
                    conversationId = "chat-1",
                    text = "hello",
                    idempotencyKey = "k-123",
                )
            )
        }
    }

    @Test
    fun `null action is ignored`() {
        val intent = createMockIntent(null, chatId = "chat-1", ownerUserId = "user-1")
        receiver.onReceive(context, intent)

        coVerify(exactly = 0) { coordinator.markRead(any(), any()) }
        coVerify(exactly = 0) { quickReplyUseCase.reply(any()) }
    }

    @Test
    fun `null remote input text is rejected`() {
        mockkStatic(RemoteInput::class)
        every { RemoteInput.getResultsFromIntent(any()) } returns null
        every {
            QuickReplyPolicy.canAttemptReply(context, "chat-1", null)
        } returns SyncVerdict.Rejected("empty_text")

        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_REPLY,
            chatId = "chat-1",
            ownerUserId = "user-1",
        )

        receiver.onReceive(context, intent)

        coVerify(exactly = 0) { quickReplyUseCase.reply(any()) }
    }

    @Test
    fun `reply failure is swallowed and does not throw`() {
        mockkStatic(RemoteInput::class)
        val bundle = mockk<Bundle>()
        every { bundle.getCharSequence(NotificationQuickReplyReceiver.KEY_TEXT_REPLY) } returns "hello"
        every { RemoteInput.getResultsFromIntent(any()) } returns bundle
        every {
            QuickReplyPolicy.canAttemptReply(context, "chat-1", "hello")
        } returns SyncVerdict.Allowed(text = "hello", ownerUserId = "user-1")
        every { QuickReplyPolicy.dedupeKey("user-1", "chat-1", "hello") } returns "k-123"
        coEvery {
            quickReplyUseCase.reply(any())
        } returns Result.failure(RuntimeException("boom"))

        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_REPLY,
            chatId = "chat-1",
            ownerUserId = "user-1",
        )

        receiver.onReceive(context, intent)

        coVerify(exactly = 1) { quickReplyUseCase.reply(any()) }
    }

    @Test
    fun `mark read with blank owner delegates with null owner`() {
        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_MARK_READ,
            chatId = "chat-1",
            ownerUserId = "",
        )

        receiver.onReceive(context, intent)

        coVerify(exactly = 1) { coordinator.markRead("chat-1", null) }
    }

    @Test
    fun `purge in progress blocks reply`() {
        every { SecureSessionManager.isPurgeInProgress() } returns true
        every {
            NotificationIntentPolicy.belongsToCurrentAccount("user-1", "user-1", true)
        } returns false

        val intent = createMockIntent(
            actionName = NotificationQuickReplyReceiver.ACTION_REPLY,
            chatId = "chat-1",
            ownerUserId = "user-1",
        )

        receiver.onReceive(context, intent)

        coVerify(exactly = 0) { quickReplyUseCase.reply(any()) }
    }
}
