package com.maodouchat.domain.conversation

import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.PinnedMessageDto
import com.maodouchat.core.model.PinnedMessagesListResponse
import com.maodouchat.core.model.StarMessageResponse
import com.maodouchat.core.model.TogglePinResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class ChatPinStarControllerTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakePinStarGateway : PinStarGateway {
        var pinsResult: Result<PinnedMessagesListResponse> =
            Result.success(PinnedMessagesListResponse(chatId = "c1"))
        var togglePinResult: Result<TogglePinResponse> =
            Result.success(TogglePinResponse(pinned = true))
        var togglePinHandler: ((String) -> Result<TogglePinResponse>)? = null
        var toggleStarResult: Result<StarMessageResponse> =
            Result.success(StarMessageResponse(starred = true))
        val togglePinCalls = mutableListOf<String>()
        val toggleStarCalls = mutableListOf<String>()
        var pinnedCalls = 0

        override suspend fun pinned(token: String, chatId: String): Result<PinnedMessagesListResponse> {
            pinnedCalls += 1
            return pinsResult
        }

        override suspend fun togglePin(token: String, chatId: String, messageId: String): Result<TogglePinResponse> {
            togglePinCalls += messageId
            return togglePinHandler?.invoke(messageId) ?: togglePinResult
        }

        override suspend fun toggleStar(token: String, messageId: String): Result<StarMessageResponse> {
            toggleStarCalls += messageId
            return toggleStarResult
        }
    }

    private fun message(id: String, type: MessageType = MessageType.TEXT, starred: Boolean = false) =
        Message(id = id, chatId = "c1", senderId = "me", content = "hi", type = type, starred = starred)

    private fun pin(id: String) = PinnedMessageDto(chatId = "c1", messageId = id, pinnedBy = "me", pinnedAt = 1L)

    private class Harness(
        initial: ChatDetailUiState,
        val gateway: FakePinStarGateway,
        dispatcher: CoroutineDispatcher,
        persistMessage: suspend (Message) -> Unit,
    ) {
        val uncaught = mutableListOf<Throwable>()
        @Volatile
        var live: ChatDetailUiState = initial
        var afterStateChange: (() -> Unit)? = null
        private val scope = CoroutineScope(
            SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, error ->
                uncaught += error
                afterStateChange?.invoke()
            }
        )
        val controller = ChatPinStarController(
            messagePinEnabled = { true },
            messageStarringEnabled = { true },
            secretStarBlockEnabled = { true },
            pinStarGateway = gateway,
            scope = scope,
            chatId = { "c1" },
            ownerUserId = { "me" },
            token = { "token" },
            sessionActive = { true },
            currentState = { live },
            updateState = { transform ->
                live = transform(live)
                afterStateChange?.invoke()
            },
            persistMessage = persistMessage,
            text = { message, args -> "[${message.name}:${args.joinToString(",")}]" },
        )
    }

    private fun harness(
        initial: ChatDetailUiState = ChatDetailUiState(),
        dispatcher: CoroutineDispatcher = this.dispatcher,
        persistMessage: suspend (Message) -> Unit = {},
    ) = Harness(initial, FakePinStarGateway(), dispatcher, persistMessage)

    @Test
    fun `group member without admin role cannot pin`() = runTest(dispatcher) {
        val h = harness(
            ChatDetailUiState(
                chatIsGroup = true,
                myMemberRole = "MEMBER",
                messages = listOf(message("m1")),
            )
        )
        h.controller.togglePinMessage("m1")
        advanceUntilIdle()

        assertTrue(h.gateway.togglePinCalls.isEmpty())
        assertEquals("[PIN_FORBIDDEN:]", h.live.groupEncryptionWarning)
    }

    @Test
    fun `pin at limit warns instead of calling network`() = runTest(dispatcher) {
        val h = harness(
            ChatDetailUiState(
                pinnedMessages = (1..20).map { pin("p$it") },
                messages = listOf(message("m1")),
            )
        )
        h.controller.togglePinMessage("m1")
        advanceUntilIdle()

        assertTrue(h.gateway.togglePinCalls.isEmpty())
        assertEquals("[PIN_LIMIT:20]", h.live.groupEncryptionWarning)
    }

    @Test
    fun `pin success applies server pins`() = runTest(dispatcher) {
        val h = harness(ChatDetailUiState(messages = listOf(message("m1"))))
        h.gateway.togglePinResult = Result.success(
            TogglePinResponse(pinned = true, pins = listOf(pin("m1")))
        )
        h.controller.togglePinMessage("m1")
        advanceUntilIdle()

        assertEquals(listOf("m1"), h.gateway.togglePinCalls)
        assertEquals(listOf("m1"), h.live.pinnedMessages.map { it.messageId })
        assertEquals("[PIN_SUCCESS:]", h.live.groupEncryptionWarning)
        assertFalse(h.live.isTogglingPin)
    }

    @Test
    fun `batch pin only toggles messages that need it and skips unpinnable`() = runTest(dispatcher) {
        val h = harness(
            ChatDetailUiState(
                pinnedMessages = listOf(pin("already")),
                messages = listOf(message("already"), message("todo"), message("key", MessageType.SK_DIST)),
            )
        )
        h.gateway.togglePinResult = Result.success(TogglePinResponse(pinned = true, pins = listOf(pin("todo"))))
        h.controller.togglePinMessages(listOf("already", "todo", "key"), shouldPin = true)
        advanceUntilIdle()

        assertEquals(listOf("todo"), h.gateway.togglePinCalls)
        assertEquals("[BATCH_PIN_SUCCESS:1]", h.live.groupEncryptionWarning)
    }

    @Test
    fun `star flips optimistically and confirms server value`() = runTest(dispatcher) {
        val h = harness(ChatDetailUiState(messages = listOf(message("m1"))))
        h.controller.toggleStarMessage("m1")
        advanceUntilIdle()

        assertEquals(listOf("m1"), h.gateway.toggleStarCalls)
        assertTrue(h.live.messages.single { it.id == "m1" }.starred)
        assertEquals("[STARRED:]", h.live.groupEncryptionWarning)
    }

    @Test
    fun `star restores original on failure`() = runTest(dispatcher) {
        val h = harness(ChatDetailUiState(messages = listOf(message("m1", starred = true))))
        h.gateway.toggleStarResult = Result.failure(RuntimeException("boom"))
        h.controller.toggleStarMessage("m1")
        advanceUntilIdle()

        assertTrue(h.live.messages.single { it.id == "m1" }.starred)
        assertEquals("boom", h.live.groupEncryptionWarning)
    }

    @Test
    fun `star blocked in secret chat when flag on`() = runTest(dispatcher) {
        val h = harness(
            ChatDetailUiState(isSecretChat = true, messages = listOf(message("m1")))
        )
        h.controller.toggleStarMessage("m1")
        advanceUntilIdle()

        assertTrue(h.gateway.toggleStarCalls.isEmpty())
        assertEquals("[SECRET_STAR_BLOCKED:]", h.live.groupEncryptionWarning)
    }

    @Test
    fun `refresh loads pins when session active`() = runTest(dispatcher) {
        val h = harness()
        h.gateway.pinsResult = Result.success(
            PinnedMessagesListResponse(chatId = "c1", pins = listOf(pin("m1"), pin("m2")))
        )
        h.controller.refreshPinnedMessages("me")

        assertEquals(1, h.gateway.pinnedCalls)
        assertEquals(listOf("m1", "m2"), h.live.pinnedMessages.map { it.messageId })
    }

    @Test
    fun `batch pin server failure surfaces warning and clears toggling`() = runTest(dispatcher) {
        val h = harness(ChatDetailUiState(messages = listOf(message("m1"))))
        h.gateway.togglePinResult = Result.failure(RuntimeException("server-down"))

        h.controller.togglePinMessages(listOf("m1"), shouldPin = true)
        advanceUntilIdle()

        assertFalse(h.live.isTogglingPin)
        assertEquals("[PIN_FAILED:]", h.live.groupEncryptionWarning)
    }

    @Test
    fun `batch pin failure remains visible when later call is cancelled`() = runTest(dispatcher) {
        val h = harness(
            ChatDetailUiState(messages = listOf(message("m1"), message("m2")))
        )
        h.gateway.togglePinHandler = { messageId ->
            if (messageId == "m1") {
                Result.failure(RuntimeException("server-down"))
            } else {
                throw CancellationException("cancelled")
            }
        }

        h.controller.togglePinMessages(listOf("m1", "m2"), shouldPin = true)
        advanceUntilIdle()

        assertFalse(h.live.isTogglingPin)
        assertEquals("[PIN_FAILED:]", h.live.groupEncryptionWarning)
    }

    @Test
    fun `star persistence failure keeps server star and warns`() {
        val settled = CountDownLatch(1)
        val h = harness(
            initial = ChatDetailUiState(messages = listOf(message("m1"))),
            dispatcher = Dispatchers.Unconfined,
            persistMessage = { throw IOException("disk full") },
        )
        h.afterStateChange = {
            if (h.uncaught.isNotEmpty() || h.live.groupEncryptionWarning == "[STAR_FAILED:]") {
                settled.countDown()
            }
        }

        h.controller.toggleStarMessage("m1")

        assertTrue("star persistence did not settle", settled.await(5, TimeUnit.SECONDS))
        assertTrue("persistence error escaped: ${h.uncaught}", h.uncaught.isEmpty())
        assertTrue(h.live.messages.single { it.id == "m1" }.starred)
        assertEquals("[STAR_FAILED:]", h.live.groupEncryptionWarning)
    }

    @Test
    fun `star persistence cancellation is rethrown and keeps server state`() {
        val settled = CountDownLatch(1)
        val cancellation = CancellationException("persist cancelled")
        lateinit var launchedJob: Job
        val completionCause = arrayOfNulls<Throwable>(1)
        val h = harness(
            initial = ChatDetailUiState(messages = listOf(message("m1"))),
            dispatcher = Dispatchers.Unconfined,
            persistMessage = {
                val currentJob = currentCoroutineContext()[Job]
                launchedJob = currentJob!!.parent!!
                launchedJob.invokeOnCompletion { cause ->
                    completionCause[0] = cause
                    settled.countDown()
                }
                throw cancellation
            },
        )

        h.controller.toggleStarMessage("m1")

        assertTrue("star persistence did not finish", settled.await(5, TimeUnit.SECONDS))
        assertTrue(
            "server-confirmed star must remain visible after persistence cancellation",
            h.live.messages.single { it.id == "m1" }.starred,
        )
        assertEquals("[STARRED:]", h.live.groupEncryptionWarning)
        assertTrue(launchedJob.isCancelled)
        assertTrue(
            "persist CancellationException must be rethrown",
            generateSequence(completionCause[0]) { it.cause }.any { it === cancellation },
        )
        assertTrue(h.uncaught.isEmpty())
    }

    @Test
    fun `batch star persistence failure continues and warns`() {
        val settled = CountDownLatch(1)
        val h = harness(
            initial = ChatDetailUiState(messages = listOf(message("m1"), message("m2"))),
            dispatcher = Dispatchers.Unconfined,
            persistMessage = { throw IOException("disk full") },
        )
        h.afterStateChange = {
            if (
                h.uncaught.isNotEmpty() ||
                (h.gateway.toggleStarCalls.size == 2 && h.live.groupEncryptionWarning == "[STAR_FAILED:]")
            ) {
                settled.countDown()
            }
        }

        h.controller.toggleStarMessagesBatch(listOf("m1", "m2"), shouldStar = true)

        assertTrue("batch star persistence did not settle", settled.await(5, TimeUnit.SECONDS))
        assertTrue("persistence error escaped: ${h.uncaught}", h.uncaught.isEmpty())
        assertEquals(listOf("m1", "m2"), h.gateway.toggleStarCalls)
        assertTrue(h.live.messages.all { it.starred })
        assertEquals("[STAR_FAILED:]", h.live.groupEncryptionWarning)
    }
}
