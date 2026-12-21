package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.User
import com.maodouchat.core.model.mergeMessageVersions
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ChatInlineSendControllerTest {

    private val dispatcher = UnconfinedTestDispatcher()

    private val me = User(id = "owner-1", name = "Me")
    private val peer = User(id = "u2", name = "U2")
    private val chat = Chat(id = "c1", participants = listOf(me, peer))

    // res id 替身：domain 测试看不到 app R。
    private val expiredRes = 1003
    private val failedRes = 1006
    private val cryptoRes = 1007
    private val networkRes = 1008

    private fun fakeFacade(
        staged: MutableList<Message> = mutableListOf(),
        stageError: Throwable? = null,
        stageHandler: suspend (Message) -> Unit = { message ->
            if (stageError != null) throw stageError
            staged += message
        },
    ) = ChatOutgoingFacade(
        getCachedConversation = { chat },
        fetchConversations = { listOf(chat) },
        createDirectConversation = { _, _, _ -> chat },
        cacheConversation = {},
        ensureLocalCryptoReady = { _, _ -> true },
        isBotUserId = { false },
        isOwnerSessionCurrent = { true },
        errors = OutgoingConversationErrors(
            notLoggedIn = { "not logged in" },
            recipientNotReady = { "not ready" },
            cannotSendToSelf = { "self" },
        ),
        currentRequest = {
            OutgoingConversationRequest(
                ownerUserId = "owner-1",
                authToken = "tok",
                activeConversationId = "c1",
                constructorConversationId = "",
                paintedConversation = null,
                activeContactId = "u2",
                createSecretConversation = false,
            )
        },
        hydrateConversation = { resolvedChat, _, peerId -> ResolvedOutgoingChat(resolvedChat.id, resolvedChat, peerId) },
        stageDurableMessage = { message, _, _, _ -> stageHandler(message) },
        retryDurableMessage = { message, _, _, _ -> stageHandler(message) },
        persistFailedMessage = {},
    )

    private class Harness(
        var current: ChatDetailUiState,
        val staged: MutableList<Message> = mutableListOf(),
        val sentEvents: MutableList<Triple<String, String, String>> = mutableListOf(),
        val completions: ConcurrentHashMap<String, CompletableDeferred<Boolean>> = ConcurrentHashMap(),
        val warnings: MutableList<Pair<String, Throwable?>> = mutableListOf(),
    )

    private fun Harness.controller(
        scope: CoroutineScope,
        stageError: Throwable? = null,
        token: String = "tok",
        ownerUserId: String = "owner-1",
        stageHandler: suspend (Message) -> Unit = { message ->
            if (stageError != null) throw stageError
            staged += message
        },
    ) = ChatInlineSendController(
        scope = scope,
        ownerUserId = { ownerUserId },
        token = { token },
        activeChatId = { "c1" },
        updateState = { transform -> current = transform(current) },
        textProvider = { id, args ->
            buildString {
                append("text:")
                append(id)
                args.forEach { append(":").append(it) }
            }
        },
        mergeMessages = ::mergeMessageVersions,
        completions = completions,
        outgoingFacade = fakeFacade(staged, stageError, stageHandler),
        onMessageSent = { chatId, preview, typeName -> sentEvents += Triple(chatId, preview, typeName) },
        sessionExpiredRes = expiredRes,
        sendFailureText = { kind ->
            "text:" + when (kind) {
                SendFailureKind.CRYPTO_NOT_READY -> cryptoRes
                SendFailureKind.NETWORK -> networkRes
                SendFailureKind.UNKNOWN -> failedRes
            }
        },
        logWarning = { message, error -> warnings += message to error },
        ioDispatcher = Dispatchers.Unconfined,
    )

    private fun state(messages: List<Message> = emptyList()) = ChatDetailUiState(
        contact = peer,
        chat = chat,
        messages = messages,
    )

    @Test
    fun blankTokenReturnsNullWithWarning() = runTest(dispatcher) {
        val harness = Harness(state())
        val sent = harness.controller(backgroundScope, token = "").sendInlineContent(
            "sticker-1", MessageType.STICKER, "preview-sticker",
        )

        assertNull(sent)
        assertEquals("text:$expiredRes", harness.current.groupEncryptionWarning)
        assertFalse(harness.current.isSending)
        assertTrue(harness.current.messages.isEmpty())
        assertTrue(harness.sentEvents.isEmpty())
    }

    @Test
    fun blankOwnerReturnsNullWithWarning() = runTest(dispatcher) {
        val harness = Harness(state())
        val sent = harness.controller(backgroundScope, ownerUserId = "").sendInlineContent(
            "sticker-1", MessageType.STICKER, "preview-sticker",
        )

        assertNull(sent)
        assertEquals("text:$expiredRes", harness.current.groupEncryptionWarning)
        assertFalse(harness.current.isSending)
    }

    @Test
    fun stagedSuccessOptimisticThenStagedAndEmits() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(backgroundScope)
        val sent = controller.sendInlineContent("sticker-1", MessageType.STICKER, "preview-sticker")

        assertTrue(sent != null && sent.startsWith("m_"))
        assertEquals(1, harness.current.messages.size)
        assertEquals("sticker-1", harness.current.messages[0].content)
        assertEquals(MessageType.STICKER, harness.current.messages[0].type)
        assertEquals(sent, harness.current.messages[0].id)
        assertEquals(MessageStatus.SENDING, harness.current.messages[0].status)
        assertFalse(harness.current.isSending)
        assertEquals(1, harness.staged.size)
        assertEquals(listOf(Triple("c1", "preview-sticker", "STICKER")), harness.sentEvents)
        assertTrue(harness.completions.isEmpty())
    }

    @Test
    fun failedResultWarnsWithErrorMessage() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(backgroundScope, stageError = RuntimeException("boom"))
        val sent = controller.sendInlineContent("sticker-1", MessageType.STICKER, "preview-sticker")

        assertTrue(sent != null && sent.startsWith("m_"))
        assertEquals(1, harness.current.messages.size)
        assertEquals(MessageStatus.FAILED, harness.current.messages[0].status)
        assertFalse(harness.current.isSending)
        // 内部 message 不再上屏，未知异常回落到通用「发送失败」文案。
        assertEquals("text:$failedRes", harness.current.groupEncryptionWarning)
        assertEquals(0, harness.staged.size)
        assertTrue(harness.sentEvents.isEmpty())
        assertTrue(harness.completions.isEmpty())
        // 原始信息只进日志。
        assertEquals(1, harness.warnings.size)
        assertEquals("v2 inline enqueue failed: boom", harness.warnings[0].first)
    }

    @Test
    fun failedResultFallsBackToFailedText() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(backgroundScope, stageError = RuntimeException())
        controller.sendInlineContent("sticker-1", MessageType.STICKER, "preview-sticker")

        assertEquals(MessageStatus.FAILED, harness.current.messages[0].status)
        assertEquals("text:$failedRes", harness.current.groupEncryptionWarning)
        assertTrue(harness.sentEvents.isEmpty())
    }

    @Test
    fun failedCryptoNotReadyShowsCryptoTextAndKeepsReasonInLog() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(
            backgroundScope,
            stageError = LocalCryptoNotReadyException(),
        )
        controller.sendInlineContent("sticker-1", MessageType.STICKER, "preview-sticker")

        assertEquals("text:$cryptoRes", harness.current.groupEncryptionWarning)
        assertEquals(1, harness.warnings.size)
        assertEquals(
            "v2 inline enqueue failed: signal_local_crypto_not_ready",
            harness.warnings[0].first,
        )
    }

    @Test
    fun failedNetworkShowsNetworkText() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(
            backgroundScope,
            stageError = java.io.IOException("connection reset"),
        )
        controller.sendInlineContent("sticker-1", MessageType.STICKER, "preview-sticker")

        assertEquals("text:$networkRes", harness.current.groupEncryptionWarning)
        assertEquals("v2 inline enqueue failed: connection reset", harness.warnings[0].first)
    }

    @Test
    fun longInternalMessageIsNeverShownEvenTruncated() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(backgroundScope, stageError = RuntimeException("x".repeat(200)))
        controller.sendInlineContent("sticker-1", MessageType.STICKER, "preview-sticker")

        assertEquals("text:$failedRes", harness.current.groupEncryptionWarning)
        assertFalse(harness.current.groupEncryptionWarning!!.contains("x".repeat(10)))
    }

    @Test
    fun blankTokenDuringInFlightSendKeepsIsSendingTrue() = runTest(dispatcher) {
        val harness = Harness(
            state().copy(isSending = true, pendingSendCount = 1),
        )
        val sent = harness.controller(backgroundScope, token = "").sendInlineContent(
            "sticker-1", MessageType.STICKER, "preview-sticker",
        )

        assertNull(sent)
        assertEquals("text:$expiredRes", harness.current.groupEncryptionWarning)
        assertTrue(harness.current.isSending)
        assertEquals(1, harness.current.pendingSendCount)
    }

    @Test
    fun concurrentInlineSendsKeepIsSendingUntilAllFinish() = runTest(dispatcher) {
        val gate1 = CompletableDeferred<Unit>()
        val gate2 = CompletableDeferred<Unit>()
        val gates = mapOf("sticker-1" to gate1, "sticker-2" to gate2)
        val harness = Harness(state())
        val controller = harness.controller(
            backgroundScope,
            stageHandler = { message ->
                gates.getValue(message.content).await()
                harness.staged += message
            },
        )

        val id1 = controller.sendInlineContent("sticker-1", MessageType.STICKER, "p1")
        assertTrue(id1 != null)
        assertTrue(harness.current.isSending)
        assertEquals(1, harness.current.pendingSendCount)

        val id2 = controller.sendInlineContent("sticker-2", MessageType.STICKER, "p2")
        assertTrue(id2 != null && id2 != id1)
        assertTrue(harness.current.isSending)
        assertEquals(2, harness.current.pendingSendCount)

        gate1.complete(Unit)
        assertTrue(harness.current.isSending)
        assertEquals(1, harness.current.pendingSendCount)

        gate2.complete(Unit)
        assertFalse(harness.current.isSending)
        assertEquals(0, harness.current.pendingSendCount)
        assertEquals(2, harness.staged.size)
    }

    @Test
    fun sendInlineOnCancelledScopeReleasesPendingSendCountAndCompletions() = runTest(dispatcher) {
        val cancelledJob = kotlinx.coroutines.Job().apply { cancel() }
        val cancelledScope = CoroutineScope(cancelledJob + dispatcher)
        val harness = Harness(state())
        val sent = harness.controller(cancelledScope).sendInlineContent(
            "sticker-1", MessageType.STICKER, "preview-sticker",
        )

        assertTrue(sent != null && sent.startsWith("m_"))
        assertEquals(0, harness.current.pendingSendCount)
        assertFalse(harness.current.isSending)
        assertTrue(harness.completions.isEmpty())
        assertTrue(harness.staged.isEmpty())
    }

    @Test
    fun sendInlineWhenEnqueueThrowsNonCancellationReleasesPendingSendCount() = runTest(dispatcher) {
        val uncaught = mutableListOf<Throwable>()
        val handler = kotlinx.coroutines.CoroutineExceptionHandler { _, error -> uncaught += error }
        val errorScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + dispatcher + handler)
        val harness = Harness(state())
        var stagedOnce = false
        val facade = ChatOutgoingFacade(
            getCachedConversation = { chat },
            fetchConversations = { listOf(chat) },
            createDirectConversation = { _, _, _ -> chat },
            cacheConversation = {},
            ensureLocalCryptoReady = { _, _ -> true },
            isBotUserId = { false },
            isOwnerSessionCurrent = { if (stagedOnce) throw AssertionError("fatal inline check") else true },
            errors = OutgoingConversationErrors(
                notLoggedIn = { "not logged in" },
                recipientNotReady = { "not ready" },
                cannotSendToSelf = { "self" },
            ),
            currentRequest = {
                OutgoingConversationRequest(
                    ownerUserId = "owner-1",
                    authToken = "tok",
                    activeConversationId = "c1",
                    constructorConversationId = "",
                    paintedConversation = null,
                    activeContactId = "u2",
                    createSecretConversation = false,
                )
            },
            hydrateConversation = { resolvedChat, _, peerId -> ResolvedOutgoingChat(resolvedChat.id, resolvedChat, peerId) },
            stageDurableMessage = { message, _, _, _ ->
                stagedOnce = true
                harness.staged += message
            },
            retryDurableMessage = { message, _, _, _ -> harness.staged += message },
            persistFailedMessage = {},
        )
        val controller = ChatInlineSendController(
            scope = errorScope,
            ownerUserId = { "owner-1" },
            token = { "tok" },
            activeChatId = { "c1" },
            updateState = { transform -> harness.current = transform(harness.current) },
            textProvider = { id, _ -> "text:$id" },
            mergeMessages = ::mergeMessageVersions,
            completions = harness.completions,
            outgoingFacade = facade,
            onMessageSent = { chatId, preview, typeName -> harness.sentEvents += Triple(chatId, preview, typeName) },
            sessionExpiredRes = expiredRes,
            sendFailureText = { "text:$failedRes" },
            logWarning = { message, error -> harness.warnings += message to error },
            ioDispatcher = Dispatchers.Unconfined,
        )

        val sent = controller.sendInlineContent("sticker-1", MessageType.STICKER, "preview-sticker")

        assertTrue(sent != null && sent.startsWith("m_"))
        assertEquals(0, harness.current.pendingSendCount)
        assertFalse(harness.current.isSending)
        assertTrue(harness.completions.isEmpty())
        assertEquals(1, uncaught.size)
        assertTrue(uncaught.single() is AssertionError)
    }

    @Test
    fun sendInlineCancelledInFlightDecrementsPendingSendCountExactlyOnce() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val parentJob = kotlinx.coroutines.SupervisorJob()
        val sendScope = CoroutineScope(parentJob + dispatcher)
        val harness = Harness(state())
        val controller = harness.controller(
            sendScope,
            stageHandler = { message ->
                gate.await()
                harness.staged += message
            },
        )

        val sent = controller.sendInlineContent("sticker-1", MessageType.STICKER, "preview-sticker")
        assertTrue(sent != null)
        assertEquals(1, harness.current.pendingSendCount)
        assertTrue(harness.current.isSending)

        parentJob.cancel()
        assertEquals(0, harness.current.pendingSendCount)
        assertFalse(harness.current.isSending)
        assertTrue(harness.completions.isEmpty())
    }
}
