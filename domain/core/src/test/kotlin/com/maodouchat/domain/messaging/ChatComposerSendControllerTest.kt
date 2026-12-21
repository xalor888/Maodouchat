package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.User
import com.maodouchat.core.model.mergeMessageVersions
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
class ChatComposerSendControllerTest {

    private val dispatcher = UnconfinedTestDispatcher()

    private val me = User(id = "owner-1", name = "Me")
    private val peer = User(id = "u2", name = "U2")
    private val chat = Chat(id = "c1", participants = listOf(me, peer))

    // res id 替身：domain 测试看不到 app R。
    private val inFlightRes = 1001
    private val emptyRes = 1002
    private val expiredRes = 1003
    private val blockedRes = 1004
    private val mentionRes = 1005
    private val failedRes = 1006
    private val cryptoRes = 1007
    private val networkRes = 1008

    private fun fakeFacade(
        staged: MutableList<Message> = mutableListOf(),
        stageError: Throwable? = null,
        convergence: MutableList<Pair<String, Throwable>> = mutableListOf(),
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
        onConvergenceWarning = { message, error -> convergence += message to error },
    )

    private class Harness(
        var current: ChatDetailUiState,
        val staged: MutableList<Message> = mutableListOf(),
        val commits: MutableList<Unit> = mutableListOf(),
        val failures: MutableList<Unit> = mutableListOf(),
        val botInbox: MutableList<List<Any?>> = mutableListOf(),
        val clearedDrafts: MutableList<Unit> = mutableListOf(),
        val warnings: MutableList<Pair<String, Throwable?>> = mutableListOf(),
        val convergence: MutableList<Pair<String, Throwable>> = mutableListOf(),
    )

    private fun Harness.controller(
        scope: CoroutineScope,
        stageError: Throwable? = null,
        token: String = "tok",
        requireSilentSend: Boolean = true,
        botInboxError: Throwable? = null,
        stageHandler: suspend (Message) -> Unit = { message ->
            if (stageError != null) throw stageError
            staged += message
        },
    ) = ChatComposerSendController(
        scope = scope,
        ownerUserId = { "owner-1" },
        token = { token },
        activeChatId = { "c1" },
        chatId = { "c1" },
        currentState = { current },
        updateState = { transform -> current = transform(current) },
        textProvider = { id, args ->
            buildString {
                append("text:")
                append(id)
                args.forEach { append(":").append(it) }
            }
        },
        requireSilentSend = { requireSilentSend },
        composeContentWithMeta = { text, _ -> text },
        mergeMessages = ::mergeMessageVersions,
        clearDraft = { clearedDrafts += Unit },
        maybeForwardBotInbox = { liveToken, chatId, plaintext, isGroup, peerId ->
            botInbox += listOf(liveToken, chatId, plaintext, isGroup, peerId)
            if (botInboxError != null) throw botInboxError
        },
        outgoingFacade = fakeFacade(staged, stageError, convergence, stageHandler),
        mentionsEnabled = { true },
        logWarning = { message, error -> warnings += message to error },
        sendInFlightRes = inFlightRes,
        sendEmptyRes = emptyRes,
        sessionExpiredRes = expiredRes,
        blockedUserStatusRes = blockedRes,
        mentionEveryoneRestrictedRes = mentionRes,
        sendFailureText = { kind ->
            "text:" + when (kind) {
                SendFailureKind.CRYPTO_NOT_READY -> cryptoRes
                SendFailureKind.NETWORK -> networkRes
                SendFailureKind.UNKNOWN -> failedRes
            }
        },
        ioDispatcher = Dispatchers.Unconfined,
    )

    private fun state(
        inputText: String = "hi",
        isSending: Boolean = false,
        silentSend: Boolean = false,
        isContactBlocked: Boolean = false,
        messages: List<Message> = emptyList(),
    ) = ChatDetailUiState(
        contact = peer,
        chat = chat,
        inputText = inputText,
        isSending = isSending,
        silentSend = silentSend,
        isContactBlocked = isContactBlocked,
        messages = messages,
    )

    @Test
    fun toggleSilentSendEnablesWhenAllowed() = runTest(dispatcher) {
        val harness = Harness(state())
        harness.controller(backgroundScope).toggleSilentSend()

        assertTrue(harness.current.silentSend)
    }

    @Test
    fun toggleSilentSendOffAlwaysWorks() = runTest(dispatcher) {
        val harness = Harness(state(silentSend = true))
        harness.controller(backgroundScope, requireSilentSend = false).toggleSilentSend()

        assertFalse(harness.current.silentSend)
    }

    @Test
    fun toggleSilentSendOnBlockedWhenNotAllowed() = runTest(dispatcher) {
        val harness = Harness(state())
        harness.controller(backgroundScope, requireSilentSend = false).toggleSilentSend()

        assertFalse(harness.current.silentSend)
    }

    @Test
    fun sendMessageBlankReturnsFalseWithWarning() = runTest(dispatcher) {
        val harness = Harness(state(inputText = "   "))
        val sent = harness.controller(backgroundScope).sendMessage()

        assertFalse(sent)
        assertEquals("text:$emptyRes", harness.current.groupEncryptionWarning)
        assertTrue(harness.current.messages.isEmpty())
        assertFalse(harness.current.isSending)
    }

    @Test
    fun sendMessageAllowsConcurrentInFlightSendsAndTracksPendingCount() = runTest(dispatcher) {
        val gate1 = CompletableDeferred<Unit>()
        val gate2 = CompletableDeferred<Unit>()
        val gates = mapOf("first" to gate1, "second" to gate2)
        val harness = Harness(state(inputText = "first"))
        val controller = harness.controller(
            backgroundScope,
            stageHandler = { message ->
                gates.getValue(message.content).await()
                harness.staged += message
            },
        )

        val sent1 = controller.sendMessage()
        assertTrue(sent1)
        assertEquals("", harness.current.inputText)
        assertTrue(harness.current.isSending)
        assertEquals(1, harness.current.pendingSendCount)
        assertEquals(1, harness.current.messages.size)
        val firstId = harness.current.messages[0].id

        harness.current = harness.current.copy(inputText = "second")
        val sent2 = controller.sendMessage()
        assertTrue(sent2)
        assertEquals("", harness.current.inputText)
        assertTrue(harness.current.isSending)
        assertEquals(2, harness.current.pendingSendCount)
        assertEquals(2, harness.current.messages.size)
        val secondId = harness.current.messages.first { it.content == "second" }.id
        assertTrue(firstId != secondId)

        gate1.complete(Unit)
        assertTrue(harness.current.isSending)
        assertEquals(1, harness.current.pendingSendCount)
        assertEquals(1, harness.staged.size)

        gate2.complete(Unit)
        assertFalse(harness.current.isSending)
        assertEquals(0, harness.current.pendingSendCount)
        assertEquals(2, harness.staged.size)
    }

    @Test
    fun sendMessageDoubleTapAfterInputClearedIsRejected() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val harness = Harness(state(inputText = "same"))
        val controller = harness.controller(
            backgroundScope,
            stageHandler = { message ->
                gate.await()
                harness.staged += message
            },
        )

        assertTrue(controller.sendMessage())
        assertEquals("", harness.current.inputText)
        assertEquals(1, harness.current.messages.size)
        assertTrue(harness.current.isSending)
        assertEquals(1, harness.current.pendingSendCount)

        val secondTap = controller.sendMessage()
        assertFalse(secondTap)
        assertEquals("text:$emptyRes", harness.current.groupEncryptionWarning)
        assertEquals(1, harness.current.messages.size)
        assertTrue(harness.current.isSending)
        assertEquals(1, harness.current.pendingSendCount)

        gate.complete(Unit)
        assertFalse(harness.current.isSending)
        assertEquals(0, harness.current.pendingSendCount)
        assertEquals(1, harness.staged.size)
    }

    @Test
    fun sendMessageConcurrentFailureOnlyMarksFailedBubbleAndKeepsOtherInFlight() = runTest(dispatcher) {
        val gate1 = CompletableDeferred<Unit>()
        val gate2 = CompletableDeferred<Unit>()
        val harness = Harness(state(inputText = "will-fail"))
        val controller = harness.controller(
            backgroundScope,
            stageHandler = { message ->
                if (message.content == "will-fail") {
                    gate1.await()
                    throw RuntimeException("boom")
                } else {
                    gate2.await()
                    harness.staged += message
                }
            },
        )

        assertTrue(controller.sendMessage())
        harness.current = harness.current.copy(inputText = "will-succeed")
        assertTrue(controller.sendMessage())
        assertEquals(2, harness.current.pendingSendCount)
        assertTrue(harness.current.isSending)

        gate1.complete(Unit)
        val failedMsg = harness.current.messages.first { it.content == "will-fail" }
        val pendingMsg = harness.current.messages.first { it.content == "will-succeed" }
        assertEquals(MessageStatus.FAILED, failedMsg.status)
        assertEquals(MessageStatus.SENDING, pendingMsg.status)
        assertEquals("text:$failedRes", harness.current.groupEncryptionWarning)
        assertEquals(1, harness.current.pendingSendCount)
        assertTrue(harness.current.isSending)

        gate2.complete(Unit)
        assertEquals(MessageStatus.FAILED, harness.current.messages.first { it.content == "will-fail" }.status)
        assertEquals(MessageStatus.SENDING, harness.current.messages.first { it.content == "will-succeed" }.status)
        assertEquals(0, harness.current.pendingSendCount)
        assertFalse(harness.current.isSending)
        assertEquals(1, harness.staged.size)
    }

    @Test
    fun sendMessageNoSessionReturnsFalse() = runTest(dispatcher) {
        val harness = Harness(state())
        val sent = harness.controller(backgroundScope, token = "").sendMessage()

        assertFalse(sent)
        assertEquals("text:$expiredRes", harness.current.groupEncryptionWarning)
    }

    @Test
    fun sendMessageBlockedContactReturnsFalse() = runTest(dispatcher) {
        val harness = Harness(state(isContactBlocked = true))
        val sent = harness.controller(backgroundScope).sendMessage()

        assertFalse(sent)
        assertEquals("text:$blockedRes:U2", harness.current.groupEncryptionWarning)
    }

    @Test
    fun sendMessageAllowStagesOptimisticAndCommits() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(backgroundScope)
        val sent = controller.sendMessage(
            onDurableCommit = { harness.commits += Unit },
            onDurableFailure = { harness.failures += Unit },
        )

        assertTrue(sent)
        assertEquals(1, harness.current.messages.size)
        assertEquals("hi", harness.current.messages[0].content)
        assertEquals(MessageStatus.SENDING, harness.current.messages[0].status)
        assertEquals("", harness.current.inputText)
        assertFalse(harness.current.isSending)
        assertEquals(1, harness.staged.size)
        assertEquals(1, harness.commits.size)
        assertEquals(0, harness.failures.size)
        assertEquals(1, harness.clearedDrafts.size)
        assertEquals(
            listOf(listOf<Any?>("tok", "c1", "hi", false, "u2")),
            harness.botInbox,
        )
    }

    @Test
    fun sendMessagePostCommitSideEffectFailureKeepsBubbleUnfailed() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(
            backgroundScope,
            botInboxError = IllegalStateException("bot inbox down"),
        )

        val sent = controller.sendMessage(
            onDurableCommit = { harness.commits += Unit },
            onDurableFailure = { harness.failures += Unit },
        )

        assertTrue(sent)
        assertEquals(1, harness.current.messages.size)
        assertEquals(MessageStatus.SENDING, harness.current.messages[0].status)
        assertFalse(harness.current.isSending)
        assertNull(harness.current.groupEncryptionWarning)
        assertEquals(1, harness.commits.size)
        assertEquals(0, harness.failures.size)
        assertEquals(1, harness.staged.size)
        assertEquals(1, harness.convergence.size)
        assertTrue(harness.convergence.single().first.contains("afterDurableCommit"))
    }

    @Test
    fun sendMessageStageFailureWarnsAndLogs() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(backgroundScope, stageError = RuntimeException("boom"))
        val sent = controller.sendMessage(
            onDurableCommit = { harness.commits += Unit },
            onDurableFailure = { harness.failures += Unit },
        )

        assertTrue(sent)
        assertEquals(1, harness.current.messages.size)
        assertEquals(MessageStatus.FAILED, harness.current.messages[0].status)
        assertFalse(harness.current.isSending)
        // 内部 message 不再上屏，未知异常回落到通用「发送失败」文案。
        assertEquals("text:$failedRes", harness.current.groupEncryptionWarning)
        assertEquals(0, harness.commits.size)
        assertEquals(1, harness.failures.size)
        assertEquals(0, harness.staged.size)
        assertTrue(harness.botInbox.isEmpty())
        assertEquals(1, harness.warnings.size)
        // 原始信息只进日志。
        assertEquals("v2 text enqueue failed: boom", harness.warnings[0].first)
    }

    @Test
    fun sendMessageCryptoNotReadyShowsCryptoTextAndLogsReason() = runTest(dispatcher) {
        val harness = Harness(state())
        val controller = harness.controller(
            backgroundScope,
            stageError = LocalCryptoNotReadyException(),
        )
        controller.sendMessage()

        assertEquals(MessageStatus.FAILED, harness.current.messages[0].status)
        assertEquals("text:$cryptoRes", harness.current.groupEncryptionWarning)
        assertEquals(1, harness.warnings.size)
        // 内部 reason 仍完整保留在日志里，便于排查。
        assertEquals(
            "v2 text enqueue failed: signal_local_crypto_not_ready",
            harness.warnings[0].first,
        )
    }

    @Test
    fun sendMessageWrappedCryptoNotReadyStillShowsCryptoText() = runTest(dispatcher) {
        val harness = Harness(state())
        val wrapped = IllegalStateException(
            "outer",
            LocalCryptoNotReadyException(),
        )
        harness.controller(backgroundScope, stageError = wrapped).sendMessage()

        assertEquals("text:$cryptoRes", harness.current.groupEncryptionWarning)
    }

    @Test
    fun sendMessageTimeoutShowsNetworkText() = runTest(dispatcher) {
        val harness = Harness(state())
        harness.controller(
            backgroundScope,
            stageError = java.net.SocketTimeoutException("read timed out"),
        ).sendMessage()

        assertEquals("text:$networkRes", harness.current.groupEncryptionWarning)
        assertEquals(1, harness.warnings.size)
        assertEquals("v2 text enqueue failed: read timed out", harness.warnings[0].first)
    }

    @Test
    fun sendMessageApiTimeoutShowsNetworkText() = runTest(dispatcher) {
        val harness = Harness(state())
        harness.controller(
            backgroundScope,
            stageError = com.maodouchat.core.model.ApiException(
                kind = com.maodouchat.core.model.ApiFailureKind.TIMEOUT,
            ),
        ).sendMessage()

        assertEquals("text:$networkRes", harness.current.groupEncryptionWarning)
    }

    @Test
    fun sendMessageOnCancelledScopeReleasesPendingSendCount() = runTest(dispatcher) {
        val cancelledJob = kotlinx.coroutines.Job().apply { cancel() }
        val cancelledScope = CoroutineScope(cancelledJob + dispatcher)
        val harness = Harness(state())
        val controller = harness.controller(cancelledScope)

        val sent = controller.sendMessage()

        assertTrue(sent)
        assertEquals(0, harness.current.pendingSendCount)
        assertFalse(harness.current.isSending)
        assertTrue(harness.staged.isEmpty())
    }

    @Test
    fun sendMessageWhenEnqueueThrowsNonCancellationReleasesPendingSendCount() = runTest(dispatcher) {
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
            isOwnerSessionCurrent = { if (stagedOnce) throw AssertionError("fatal session check") else true },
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
        val controller = ChatComposerSendController(
            scope = errorScope,
            ownerUserId = { "owner-1" },
            token = { "tok" },
            activeChatId = { "c1" },
            chatId = { "c1" },
            currentState = { harness.current },
            updateState = { transform -> harness.current = transform(harness.current) },
            textProvider = { id, _ -> "text:$id" },
            requireSilentSend = { true },
            composeContentWithMeta = { text, _ -> text },
            mergeMessages = ::mergeMessageVersions,
            clearDraft = {},
            maybeForwardBotInbox = { _, _, _, _, _ -> },
            outgoingFacade = facade,
            mentionsEnabled = { true },
            logWarning = { message, error -> harness.warnings += message to error },
            sendInFlightRes = inFlightRes,
            sendEmptyRes = emptyRes,
            sessionExpiredRes = expiredRes,
            blockedUserStatusRes = blockedRes,
            mentionEveryoneRestrictedRes = mentionRes,
            sendFailureText = { "text:$failedRes" },
            ioDispatcher = Dispatchers.Unconfined,
        )

        val sent = controller.sendMessage()

        assertTrue(sent)
        assertEquals(0, harness.current.pendingSendCount)
        assertFalse(harness.current.isSending)
        assertEquals(1, uncaught.size)
        assertTrue(uncaught.single() is AssertionError)
    }

    @Test
    fun sendMessageCancelledInFlightDecrementsPendingSendCountExactlyOnce() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val parentJob = kotlinx.coroutines.SupervisorJob()
        val sendScope = CoroutineScope(parentJob + dispatcher)
        val harness = Harness(state(inputText = "first"))
        val controller = harness.controller(
            sendScope,
            stageHandler = { message ->
                gate.await()
                harness.staged += message
            },
        )

        assertTrue(controller.sendMessage())
        assertEquals(1, harness.current.pendingSendCount)
        assertTrue(harness.current.isSending)

        parentJob.cancel()
        assertEquals(0, harness.current.pendingSendCount)
        assertFalse(harness.current.isSending)
    }
}
