package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.crypto.SignalProtocolAccess
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.domain.conversation.AttachmentFinalizedEvent
import com.maodouchat.domain.messaging.ChatExportProgress
import com.maodouchat.domain.messaging.ComposerLengthPolicy
import com.maodouchat.group.GroupDetailAccess
import com.maodouchat.util.RuntimeFlags
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class ChatDetailViewModelDecompositionTest {

    private val chatDetailDir: File
        get() = listOf(
            File("src/main/java/com/maodouchat/ui/screen/chatdetail"),
            File("app/src/main/java/com/maodouchat/ui/screen/chatdetail"),
        ).first { it.isDirectory }

    @Test
    fun `ChatDetailViewModel facade respects line budget and drops duplicate or dead delegates`() {
        val vmFile = File(chatDetailDir, "ChatDetailViewModel.kt")
        val vmLines = vmFile.readLines().size
        assertTrue("ChatDetailViewModel.kt should stay under 260 lines, got $vmLines", vmLines < 260)

        val vmCode = stripComments(vmFile.readText())
        assertFalse(
            "ChatDetailViewModel should not keep private deps pass-through getters",
            Regex("""private\s+val\s+[A-Za-z0-9_]+\s+get\(\)\s*=\s*deps\.""").containsMatchIn(vmCode),
        )
        val removedDeclarations = listOf(
            "messageGateway",
            "messageTerminalStore",
            "conversationMessageMutationCoordinator",
            "conversationReactionCoordinator",
            "outgoingFacade",
            "conversationScheduleCoordinator",
            "chatScheduleController",
            "groupMessagingCoordinator",
            "groupLifecycleCoordinator",
            "groupLifecycleService",
            "attachmentPreparationJobs",
            "groupSecurityStateController",
            "mediaStateController",
            "recipientId",
            "refreshBlockState",
            "maybeForwardBotInbox",
            "isSenderKeyMessage",
        )
        removedDeclarations.forEach { symbol ->
            assertFalse(
                "Dead declaration '$symbol' must not return to ChatDetailViewModel.kt",
                Regex("""\b$symbol\b""").containsMatchIn(vmCode),
            )
        }

        val uiStateIndex = vmCode.indexOf("internal val _uiState = MutableStateFlow(ChatDetailUiState())")
        val depsIndex = vmCode.indexOf("internal val deps = ChatDetailDeps(application, host = this)")
        assertTrue(uiStateIndex >= 0 && depsIndex > uiStateIndex)
        assertTrue(vmCode.contains("deps.chatExportController.cancelExport(userInitiated = false)"))

        val fileBudgets = mapOf(
            "ChatDetailViewModelBootstrap.kt" to 220,
            "ChatDetailMediaStore.kt" to 90,
            "ChatDetailViewModelPorts.kt" to 140,
            "ChatDetailAiStore.kt" to 160,
            "ChatDetailDraft.kt" to 160,
            "ChatDetailViewModelDecrypt.kt" to 50,
        )
        fileBudgets.forEach { (name, budget) ->
            val file = File(chatDetailDir, name)
            assertTrue("Expected $name to exist", file.isFile)
            val lineCount = file.readLines().size
            assertTrue("$name should stay under $budget lines, got $lineCount", lineCount < budget)
        }
    }

    @Test
    fun `applyNavigationTargetUpdate preserves missing fields and ignores all-null updates`() {
        val base = ChatDetailUiState(
            navigationTargetMessageId = "m1",
            navigationTargetTopicId = "t1",
        )
        assertSame(base, applyNavigationTargetUpdate(base, null, null))
        assertEquals(
            base.copy(navigationTargetMessageId = "m2"),
            applyNavigationTargetUpdate(base, "m2", null),
        )
        assertEquals(
            base.copy(navigationTargetTopicId = "t2"),
            applyNavigationTargetUpdate(base, null, "t2"),
        )
        assertEquals(
            base.copy(navigationTargetMessageId = "m3", navigationTargetTopicId = "t3"),
            applyNavigationTargetUpdate(base, "m3", "t3"),
        )
    }

    @Test
    fun `observeNavigationTargets ignores blanks and tracks cleared ids before re-targeting`() = runTest {
        val vm = mockk<ChatDetailViewModel>()
        val stateFlow = MutableStateFlow(
            ChatDetailUiState(navigationTargetMessageId = "m1", navigationTargetTopicId = "t1"),
        )
        every { vm._uiState } returns stateFlow
        val handle = SavedStateHandle(mapOf("messageId" to "m1", "topicId" to "t1"))

        val job = launch { vm.observeNavigationTargets(handle, initialMessageId = "m1", initialTopicId = "t1") }
        try {
            runCurrent()
            handle["messageId"] = "   "
            handle["topicId"] = null
            runCurrent()
            assertEquals("m1", stateFlow.value.navigationTargetMessageId)
            assertEquals("t1", stateFlow.value.navigationTargetTopicId)

            handle["messageId"] = "m1"
            runCurrent()
            assertEquals("m1", stateFlow.value.navigationTargetMessageId)

            handle["topicId"] = "t2"
            runCurrent()
            assertEquals("t2", stateFlow.value.navigationTargetTopicId)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `shouldRunDisappearingPurgeTick enforces all session and ttl guards`() {
        assertFalse(shouldRunDisappearingPurgeTick("", true, "tok", 60))
        assertFalse(shouldRunDisappearingPurgeTick("u1", false, "tok", 60))
        assertFalse(shouldRunDisappearingPurgeTick("u1", true, null, 60))
        assertFalse(shouldRunDisappearingPurgeTick("u1", true, "   ", 60))
        assertFalse(shouldRunDisappearingPurgeTick("u1", true, "tok", 0))
        assertFalse(shouldRunDisappearingPurgeTick("u1", true, "tok", -5))
        assertTrue(shouldRunDisappearingPurgeTick("u1", true, "tok", 10))
    }

    @Test
    fun `runDisappearingPurgeLoop skips guarded ticks and purges when eligible`() = runTest {
        val vm = mockk<ChatDetailViewModel>()
        val stateFlow = MutableStateFlow(ChatDetailUiState(disappearingMessageSeconds = 0))
        var ownerId = ""
        var token: String? = "tok"
        var gateAllows = true
        var gateChecks = 0
        var purgeCount = 0
        every { vm._uiState } returns stateFlow
        every { vm.currentUserId } answers { ownerId }

        val job = launch {
            vm.runDisappearingPurgeLoop(
                intervalMs = 1_000L,
                sessionMayContinue = {
                    gateChecks += 1
                    gateAllows
                },
                tokenProvider = { token },
                onPurge = { purgeCount += 1 },
            )
        }
        try {
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(0, gateChecks)
            assertEquals(0, purgeCount)

            ownerId = "u1"
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(1, gateChecks)
            assertEquals(0, purgeCount)

            stateFlow.value = ChatDetailUiState(disappearingMessageSeconds = 30)
            gateAllows = false
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(0, purgeCount)

            gateAllows = true
            token = ""
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(0, purgeCount)

            token = "live-tok"
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(1, purgeCount)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `maybeShowNewDeviceHistoryBanner sets warning only for new device undecrypted history`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = mockk<ChatDetailViewModel>(relaxed = true)
        val deps = mockk<ChatDetailDeps>(relaxed = true)
        val signalProtocol = mockk<SignalProtocol>()
        val stateFlow = MutableStateFlow(ChatDetailUiState())
        every { vm.deps } returns deps
        every { deps.signalProtocol } returns signalProtocol
        every { vm._uiState } returns stateFlow
        every { vm.text(R.string.chat_decrypt_new_device) } returns app.getString(R.string.chat_decrypt_new_device)
        every { deps.decryptStatus.isSyncFailurePlaceholder(any()) } answers {
            firstArg<Message>().content == "placeholder"
        }

        every { signalProtocol.wasIdentityRestoredFromStore() } returns true
        vm.maybeShowNewDeviceHistoryBanner(listOf(Message(id = "m1", chatId = "c1", senderId = "u1", type = MessageType.TEXT, content = "placeholder")))
        assertNull(stateFlow.value.groupEncryptionWarning)

        every { signalProtocol.wasIdentityRestoredFromStore() } returns false
        vm.maybeShowNewDeviceHistoryBanner(listOf(Message(id = "m2", chatId = "c1", senderId = "u1", type = MessageType.TEXT, content = "readable")))
        assertNull(stateFlow.value.groupEncryptionWarning)

        stateFlow.value = ChatDetailUiState(groupEncryptionWarning = "existing")
        vm.maybeShowNewDeviceHistoryBanner(listOf(Message(id = "m3", chatId = "c1", senderId = "u1", type = MessageType.TEXT, content = "placeholder")))
        assertEquals("existing", stateFlow.value.groupEncryptionWarning)

        stateFlow.value = ChatDetailUiState()
        vm.maybeShowNewDeviceHistoryBanner(listOf(Message(id = "m4", chatId = "c1", senderId = "u1", type = MessageType.TEXT, content = "placeholder")))
        assertEquals(app.getString(R.string.chat_decrypt_new_device), stateFlow.value.groupEncryptionWarning)
    }

    @Test
    fun `blank chatId initializes invalid state, delegates stores, clips input, and tears down cleanly`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        mockkObject(
            AppDatabase.Companion,
            ChatDetailDataAccess,
            ChatDetailAccess,
            GroupDetailAccess,
            SignalProtocolAccess,
            RuntimeFlags,
        )
        var viewModel: ChatDetailViewModel? = null
        try {
            every { AppDatabase.getInstance(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiConversationProfileSource(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiChatClassificationSource(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiEmotionReplySource(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiWeeklyReportSource(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.messageRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.chatLockRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.secretTtlRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.messageSearchDao() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiSummaryRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiTaskRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiOperationRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.userRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.chatRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.chatDraftDao() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiMessageResultStore() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.attachmentTransferRepository(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.readReceiptSource() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.pendingReadReceiptStore() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.observeAttachmentTransferObservations() } returns emptyFlow()
            every { ChatDetailDataAccess.observeWaitingDeviceMessageIds(any(), any()) } returns emptyFlow()
            every { ChatDetailAccess.applicationScope } returns testScope
            every { ChatDetailAccess.attachmentFinalizedEvents } returns MutableSharedFlow<AttachmentFinalizedEvent>()
            every { ChatDetailAccess.messagingMutationEvents } returns mockk(relaxed = true)
            every { ChatDetailAccess.messagingOutbox } returns mockk(relaxed = true)
            every { ChatDetailAccess.conversationLocalStateCoordinator(any()) } returns mockk(relaxed = true)
            every { ChatDetailAccess.conversationCommandFacade() } returns mockk(relaxed = true)
            every { GroupDetailAccess.groupMessagingCoordinator(any()) } returns mockk(relaxed = true)
            every { GroupDetailAccess.groupMembershipStore } returns mockk(relaxed = true)
            val fakeSignal = mockk<SignalProtocol>(relaxed = true)
            every { fakeSignal.getDeviceId() } returns 7
            every { fakeSignal.getLocalIdentityFingerprint() } returns "fp-7"
            every { SignalProtocolAccess.protocol } returns fakeSignal
            every { RuntimeFlags.isEnabled(any(), RuntimeFlags.CHAT_DRAFTS) } returns false

            val created = ChatDetailViewModel(
                app,
                SavedStateHandle(mapOf("messageId" to "m-nav", "topicId" to "t-nav")),
            )
            viewModel = created

            val state = created.uiState.value
            assertFalse(state.isLoading)
            assertEquals(app.getString(R.string.chat_invalid_conversation), state.groupEncryptionWarning)
            assertEquals(7, state.currentDeviceId)
            assertEquals("fp-7", state.currentIdentityFingerprint)
            assertEquals("m-nav", state.navigationTargetMessageId)
            assertEquals("t-nav", state.navigationTargetTopicId)

            assertSame(created.deps.aiSummaryRepo, created.aiSummaryRepo)
            assertSame(created.deps.aiTaskRepo, created.aiTaskRepo)
            assertSame(created.deps.aiOperationRepo, created.aiOperationRepo)
            assertSame(created.deps.aiMessageResultStore, created.aiMessageResultStore)
            assertSame(created.deps.chatDraftDao, created.chatDraftDao)
            assertSame(created.deps.attachmentDownloadCoordinator, created.attachmentDownloadCoordinator)
            assertSame(created.deps.voiceRecorder, created.voiceRecorder)
            assertSame(created.deps.recordingWaveformBuffer, created.recordingWaveformBuffer)
            assertSame(created.deps.messageRepo, created.messageRepo)
            assertSame(created.deps.searchSelectionStateController, created.searchSelectionStateController)
            assertSame(created.deps.decryptStatus, created.decryptStatus)
            assertEquals(ChatExportProgress.Idle, created.exportProgress.value)

            val draftJob = Job()
            val meterJob = Job()
            try {
                created.draftSaveJob = draftJob
                assertSame(draftJob, created.deps.draftBookkeeping.draftSaveJob)
                created.draftGeneration = 9L
                assertEquals(9L, created.deps.draftBookkeeping.draftGeneration)
                created.recordingMeterJob = meterJob
                assertSame(meterJob, created.deps.recordingMeterJob)

                val oversized = "a".repeat(ComposerLengthPolicy.MAX_LENGTH + 25)
                created._uiState.value = created._uiState.value.copy(
                    hasSavedDraft = true,
                    aiSuggestions = listOf("hi"),
                    aiReplyStreamErrorCode = "err",
                    aiDraftOriginal = "old",
                    isAiReplyStreaming = true,
                )
                created.onInputChange(oversized)
                assertTrue(created.hasUserEditedInput)
                assertEquals(ComposerLengthPolicy.clip(oversized), created.uiState.value.inputText)
                assertFalse(created.uiState.value.hasSavedDraft)
                assertTrue(created.uiState.value.aiSuggestions.isEmpty())
                assertNull(created.uiState.value.aiReplyStreamErrorCode)
                assertNull(created.uiState.value.aiDraftOriginal)
                assertFalse(created.uiState.value.isAiReplyStreaming)

                val onCleared = ChatDetailViewModel::class.java.getDeclaredMethod("onCleared")
                onCleared.isAccessible = true
                onCleared.invoke(created)
                assertEquals(ChatExportProgress.Idle, created.exportProgress.value)
                assertNull(created.draftSaveJob)
                assertTrue(draftJob.isCancelled)
                verify(exactly = 0) { ChatDetailDataAccess.messageGateway(any(), any(), any()) }
            } finally {
                created.draftSaveJob = null
                created.recordingMeterJob = null
                draftJob.cancel()
                meterJob.cancel()
            }
        } finally {
            viewModel?.viewModelScope?.cancel()
            testScope.cancel()
            unmockkObject(
                RuntimeFlags,
                SignalProtocolAccess,
                GroupDetailAccess,
                ChatDetailAccess,
                ChatDetailDataAccess,
                AppDatabase.Companion,
            )
        }
    }

    private fun stripComments(text: String): String {
        val out = StringBuilder(text.length)
        var state = 0
        var index = 0
        while (index < text.length) {
            val current = text[index]
            val next = if (index + 1 < text.length) text[index + 1] else ' '
            when (state) {
                0 -> when {
                    current == '/' && next == '/' -> { state = 1; index++ }
                    current == '/' && next == '*' -> { state = 2; index++ }
                    current == '"' -> { state = 3; out.append(current) }
                    current == '\'' -> { state = 4; out.append(current) }
                    else -> out.append(current)
                }
                1 -> if (current == '\n') { state = 0; out.append(current) }
                2 -> if (current == '*' && next == '/') { state = 0; index++ }
                3 -> {
                    out.append(current)
                    if (current == '\\') { out.append(next); index++ } else if (current == '"') state = 0
                }
                4 -> {
                    out.append(current)
                    if (current == '\\') { out.append(next); index++ } else if (current == '\'') state = 0
                }
            }
            index++
        }
        return out.toString()
    }
}
