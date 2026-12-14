package com.maodouchat.security

import android.content.Context
import android.util.Log
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.dao.ChatDao
import com.maodouchat.data.local.dao.ChatLockDao
import com.maodouchat.data.local.dao.MessageDao
import com.maodouchat.data.local.dao.MessageSearchDao
import com.maodouchat.data.local.dao.SecretChatDao
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.domain.messaging.PrivacyAction
import com.maodouchat.network.TokenManager
import com.maodouchat.util.MediaCache
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultSecretConversationControllerTest {

    private val context = mockk<Context>(relaxed = true)
    private val database = mockk<AppDatabase>()
    private val chatDao = mockk<ChatDao>()
    private val chatLockDao = mockk<ChatLockDao>()
    private val messageDao = mockk<MessageDao>()
    private val messageSearchDao = mockk<MessageSearchDao>()
    private val secretChatDao = mockk<SecretChatDao>()
    private val tokenManager = mockk<TokenManager>(relaxed = true)

    private val secretChatFlow = MutableStateFlow<List<String>>(listOf("secret-1"))
    private val lockedChatFlow = MutableStateFlow<List<String>>(listOf("locked-1"))

    private var activeScope: CoroutineScope? = null

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.v(any(), any()) } returns 0
        every { Log.d(any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<Throwable>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0

        mockkObject(DisappearingMessageDestructionWorker.Companion)
        every { DisappearingMessageDestructionWorker.schedule(any(), any(), any(), any()) } returns Unit
        every { DisappearingMessageDestructionWorker.cancel(any(), any()) } returns Unit

        mockkObject(MediaCache)
        every { MediaCache.deleteSecretChatMedia(any(), any()) } returns true
        every { MediaCache.deleteCachedMediaForMessage(any(), any()) } returns true

        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns tokenManager
        every { tokenManager.getUserId() } returns "user-1"

        every { database.chatDao() } returns chatDao
        every { database.chatLockDao() } returns chatLockDao
        every { database.messageDao() } returns messageDao
        every { database.messageSearchDao() } returns messageSearchDao
        every { database.secretChatDao() } returns secretChatDao

        coEvery { chatDao.listSecretChatIds() } returns listOf("secret-1")
        coEvery { messageDao.getEarliestExpiryForChat(any(), any()) } returns null
        coEvery { chatLockDao.listLockedChatIds() } returns listOf("locked-1")
        every { chatDao.isSecretChatBlocking("secret-1") } returns true
        every { chatDao.isSecretChatBlocking(not("secret-1")) } returns false
        every { chatLockDao.isChatLockedBlocking("locked-1") } returns true
        every { chatLockDao.isChatLockedBlocking(not("locked-1")) } returns false

        every { chatDao.observeSecretChatIds() } returns secretChatFlow
        every { chatLockDao.observeLockedChatIds() } returns lockedChatFlow

        ChatLockSession.clearAll()
    }

    @After
    fun tearDown() {
        activeScope?.cancel()
        ChatLockSession.clearAll()
        unmockkAll()
    }

    @Test
    fun `capabilities caches secret and locked chats reactively`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()

        val capsSecret = controller.capabilities("secret-1")
        assertTrue(capsSecret.isSecretChat)
        assertFalse(capsSecret.isLocked)

        val capsLocked = controller.capabilities("locked-1")
        assertFalse(capsLocked.isSecretChat)
        assertTrue(capsLocked.isLocked)

        val capsNormal = controller.capabilities("normal-1")
        assertFalse(capsNormal.isSecretChat)
        assertFalse(capsNormal.isLocked)

        // Session unlock lifts isLocked flag in capabilities
        ChatLockSession.markUnlocked("locked-1")
        val capsUnlocked = controller.capabilities("locked-1")
        assertFalse(capsUnlocked.isLocked)

        controllerScope.cancel()
    }

    @Test
    fun `isAllowed correctly delegates to ConversationPrivacyPolicy`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()

        assertFalse(controller.isAllowed("secret-1", PrivacyAction.AI))
        assertFalse(controller.isAllowed("secret-1", PrivacyAction.SEARCH))
        assertFalse(controller.isAllowed("secret-1", PrivacyAction.SCREENSHOT))
        assertFalse(controller.isAllowed("secret-1", PrivacyAction.EXPORT))

        assertFalse(controller.isAllowed("locked-1", PrivacyAction.SEARCH))
        assertFalse(controller.isAllowed("locked-1", PrivacyAction.AI))
        assertFalse(controller.isAllowed("locked-1", PrivacyAction.FORWARD))
        assertFalse(controller.isAllowed("locked-1", PrivacyAction.EXPORT))
        assertFalse(controller.isAllowed("locked-1", PrivacyAction.SCREENSHOT))
        assertFalse(controller.isAllowed("locked-1", PrivacyAction.NOTIFICATION_PREVIEW))

        assertTrue(controller.isAllowed("normal-1", PrivacyAction.AI))
        assertTrue(controller.isAllowed("normal-1", PrivacyAction.SEARCH))

        controllerScope.cancel()
    }

    @Test
    fun `armOnRead arms unread messages atomically and sets expiry`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()

        coEvery { chatDao.getChatById("secret-1") } returns ChatEntity(
            id = "secret-1",
            chatType = "SECRET",
            disappearingMessageSeconds = 0
        )
        coEvery { messageDao.armMessagesOnRead("secret-1", any()) } returns 3

        controller.armOnRead("secret-1")
        advanceUntilIdle()

        coVerify(exactly = 1) { messageDao.armMessagesOnRead("secret-1", any()) }
        coVerify(exactly = 1) {
            DisappearingMessageDestructionWorker.schedule(
                context = context,
                delayMs = any(),
                chatId = "secret-1",
                ownerUserId = "user-1"
            )
        }

        controllerScope.cancel()
    }

    @Test
    fun `armOnRead schedules the earliest existing expiry not the latest timer`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        var now = 1_000_000L
        val controller = DefaultSecretConversationController(
            context,
            database,
            controllerScope,
            testDispatcher,
            nowMillis = { now },
        )
        advanceUntilIdle()

        coEvery { chatDao.getChatById("secret-1") } returns ChatEntity(
            id = "secret-1",
            chatType = "SECRET",
        )
        coEvery { messageDao.armMessagesOnRead("secret-1", any()) } returns 1
        coEvery { messageDao.getEarliestExpiryForChat("secret-1", now) } returns now + 5_000L

        controller.armOnRead("secret-1")
        advanceUntilIdle()
        verify(exactly = 1) {
            DisappearingMessageDestructionWorker.schedule(
                context = context,
                delayMs = 5_000L,
                chatId = "secret-1",
                ownerUserId = "user-1",
            )
        }

        now += 2_000L
        coEvery { messageDao.getEarliestExpiryForChat("secret-1", now) } returns 1_005_000L

        controller.armOnRead("secret-1")
        advanceUntilIdle()
        verify(exactly = 1) {
            DisappearingMessageDestructionWorker.schedule(
                context = context,
                delayMs = 3_000L,
                chatId = "secret-1",
                ownerUserId = "user-1",
            )
        }

        controllerScope.cancel()
    }

    @Test
    fun `destroy purges messages search index and secret heartbeat`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()

        coEvery { messageDao.deleteMessagesByChatId("secret-1") } returns Unit
        coEvery { messageSearchDao.deleteChatIndex("secret-1") } returns Unit
        coEvery { secretChatDao.remove("secret-1") } returns Unit

        controller.destroy("secret-1")
        advanceUntilIdle()

        coVerify(exactly = 1) { messageDao.deleteMessagesByChatId("secret-1") }
        coVerify(exactly = 1) { messageSearchDao.deleteChatIndex("secret-1") }
        coVerify(exactly = 1) { secretChatDao.remove("secret-1") }

        controllerScope.cancel()
    }

    @Test
    fun `purgeExpiredMessages deletes expired items and cleans search index`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()

        val expired = listOf("msg-1", "msg-2")
        coEvery { messageDao.getExpiredMessageIds(any()) } returns expired
        coEvery { messageDao.deleteMessagesByIds(expired) } returns Unit
        coEvery { messageSearchDao.deleteDocument(any()) } returns Unit
        coEvery { messageDao.getEarliestExpiryAfter(any()) } returns null

        val purged = controller.purgeExpiredMessages(nowMs = 100000L)

        assertEquals(expired, purged)
        coVerify(exactly = 1) { messageDao.deleteMessagesByIds(expired) }
        coVerify(exactly = 1) { messageSearchDao.deleteDocument("msg-1") }
        coVerify(exactly = 1) { messageSearchDao.deleteDocument("msg-2") }

        controllerScope.cancel()
    }

    @Test
    fun `capabilities blank id returns neutral caps`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()

        val caps = controller.capabilities("")
        assertFalse(caps.isSecretChat)
        assertFalse(caps.isLocked)

        val capsWhitespace = controller.capabilities("   ")
        assertFalse(capsWhitespace.isSecretChat)
        assertFalse(capsWhitespace.isLocked)

        controllerScope.cancel()
    }

    @Test
    fun `capabilities stay fail closed until caches load and release after`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        // 冷启动安全判定前：不能同步查 Room，也不能把未知状态当成非密聊。
        val capsCold = controller.capabilities("normal-1")
        assertTrue("缓存未就绪时按密聊处理", capsCold.isSecretChat)
        assertTrue("缓存未就绪时按锁定处理", capsCold.isLocked)
        verify(exactly = 0) { chatDao.isSecretChatBlocking(any()) }
        verify(exactly = 0) { chatLockDao.isChatLockedBlocking(any()) }

        advanceUntilIdle()

        // 安全判定完成后才允许撤掉乐观保护。
        val capsReady = controller.capabilities("normal-1")
        assertFalse(capsReady.isSecretChat)
        assertFalse(capsReady.isLocked)

        controllerScope.cancel()
    }

    @Test
    fun `getCapabilities fail closed when lock lookup throws`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val initGate = CompletableDeferred<Unit>()
        coEvery { chatDao.listSecretChatIds() } coAnswers { initGate.await(); listOf("secret-1") }
        coEvery { chatLockDao.listLockedChatIds() } coAnswers { initGate.await(); listOf("locked-1") }
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        coEvery { chatDao.isSecretChat("db-error") } returns false
        coEvery { chatLockDao.get("db-error") } throws IllegalStateException("db unavailable")

        val caps = controller.getCapabilities("db-error")

        assertTrue("查询失败时按密聊处理", caps.isSecretChat)
        assertTrue("PIN 状态查询失败时必须按锁定处理", caps.isLocked)
        controllerScope.cancel()
    }

    @Test
    fun `getCapabilities fail closed when secret lookup throws`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val initGate = CompletableDeferred<Unit>()
        coEvery { chatDao.listSecretChatIds() } coAnswers { initGate.await(); listOf("secret-1") }
        coEvery { chatLockDao.listLockedChatIds() } coAnswers { initGate.await(); listOf("locked-1") }
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        coEvery { chatDao.isSecretChat("secret-db-error") } throws IllegalStateException("db unavailable")

        val caps = controller.getCapabilities("secret-db-error")

        assertTrue("密聊状态查询失败时按密聊处理", caps.isSecretChat)
        assertTrue("密聊状态查询失败时不得放行", caps.isLocked)
        controllerScope.cancel()
    }

    @Test
    fun `dispose cancels both init collectors`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val secretCompleted = CompletableDeferred<Unit>()
        val lockedCompleted = CompletableDeferred<Unit>()
        every { chatDao.observeSecretChatIds() } returns
            MutableStateFlow(listOf("secret-1")).onCompletion { secretCompleted.complete(Unit) }
        every { chatLockDao.observeLockedChatIds() } returns
            MutableStateFlow(listOf("locked-1")).onCompletion { lockedCompleted.complete(Unit) }
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()
        assertFalse(secretCompleted.isCompleted)
        assertFalse(lockedCompleted.isCompleted)

        controller.dispose()
        advanceUntilIdle()

        assertTrue("dispose 必须取消 secret 收集器", secretCompleted.isCompleted)
        assertTrue("dispose 必须取消 locked 收集器", lockedCompleted.isCompleted)
        controllerScope.cancel()
    }

    @Test
    fun `armOnRead blank id never touches dao`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()

        controller.armOnRead("")
        advanceUntilIdle()

        coVerify(exactly = 0) { chatDao.getChatById(any()) }
        coVerify(exactly = 0) { messageDao.armMessagesOnRead(any(), any()) }

        controllerScope.cancel()
    }

    @Test
    fun `armOnRead non-secret chat with zero timer does not arm`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()

        coEvery { chatDao.getChatById("normal-1") } returns ChatEntity(
            id = "normal-1",
            chatType = "DIRECT",
            disappearingMessageSeconds = 0
        )

        controller.armOnRead("normal-1")
        advanceUntilIdle()

        coVerify(exactly = 0) { messageDao.armMessagesOnRead(any(), any()) }
        coVerify(exactly = 0) {
            DisappearingMessageDestructionWorker.schedule(
                context = any(),
                delayMs = any(),
                chatId = any(),
                ownerUserId = any()
            )
        }

        controllerScope.cancel()
    }

    @Test
    fun `purgeExpiredMessages with none expired schedules next destruction`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = CoroutineScope(testDispatcher + Job())
        activeScope = controllerScope
        val controller = DefaultSecretConversationController(context, database, controllerScope, testDispatcher)
        advanceUntilIdle()

        coEvery { messageDao.getExpiredMessageIds(any()) } returns emptyList()
        coEvery { messageDao.getEarliestExpiryAfter(any()) } returns 105000L

        val purged = controller.purgeExpiredMessages(nowMs = 100000L)

        assertTrue(purged.isEmpty())
        coVerify(exactly = 0) { messageDao.deleteMessagesByIds(any()) }
        verify(exactly = 1) {
            DisappearingMessageDestructionWorker.schedule(
                context = context,
                delayMs = 5000L,
                chatId = null,
                ownerUserId = "user-1"
            )
        }

        controllerScope.cancel()
    }
}
