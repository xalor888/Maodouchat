package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.core.model.User
import com.maodouchat.crypto.SignalProtocolAccess
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.repository.ChatRepository
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.conversation.AttachmentFinalizedEvent
import com.maodouchat.domain.messaging.DefaultConversationCommandFacade
import com.maodouchat.group.GroupDetailAccess
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatDetailDepsSplitTest {

    private val chatDetailDir: File
        get() = listOf(
            File("src/main/java/com/maodouchat/ui/screen/chatdetail"),
            File("app/src/main/java/com/maodouchat/ui/screen/chatdetail"),
        ).first { it.isDirectory }

    private val allSplitClasses = listOf(
        "ChatDetailCoreDeps",
        "ChatDetailAttachmentDeps",
        "ChatDetailConversationDeps",
        "ChatDetailGroupSecurityDeps",
        "ChatDetailMessagingDeps",
        "ChatDetailSessionDeps",
    )

    private val expectedInternalVals = setOf(
        "aiConversationProfileSource",
        "aiChatClassificationSource",
        "aiEmotionReplySource",
        "aiWeeklyReportSource",
        "messageRepo",
        "attachmentDownloadCoordinator",
        "messagePreviewController",
        "messageGateway",
        "commandFacade",
        "attachmentIntentController",
        "chatLockRepo",
        "secretTtlRepo",
        "messageTerminalStore",
        "messagingMutationFacade",
        "conversationMessageMutationCoordinator",
        "conversationReactionCoordinator",
        "aiSummaryRepo",
        "aiTaskRepo",
        "aiOperationRepo",
        "userRepo",
        "chatRepo",
        "chatDraftDao",
        "outgoingFacade",
        "conversationScheduleCoordinator",
        "chatScheduleController",
        "conversationLocalStateCoordinator",
        "voiceRecorder",
        "recordingWaveformBuffer",
        "signalProtocol",
        "groupMessagingCoordinator",
        "groupLifecycleCoordinator",
        "groupLifecycleService",
        "conversationForwardCoordinator",
        "aiMessageResultStore",
        "readReceiptBookkeeping",
        "aiBookkeeping",
        "liveLocationBookkeeping",
        "draftBookkeeping",
        "attachmentPreparationJobs",
        "inlineSendCompletions",
        "timelineStateController",
        "searchSelectionStateController",
        "groupSecurityStateController",
        "mediaStateController",
        "readReceiptCoordinator",
        "pinStarController",
        "nudgeSender",
        "retrySender",
        "attachmentSender",
        "moderationController",
        "botGroupActionController",
        "realtimeController",
        "voicePlaybackReporter",
        "messageMutationController",
        "chatSettingToggleController",
        "chatJumpController",
        "chatCaptureAlertController",
        "composerSendController",
        "inlineSendController",
        "contactCardController",
        "aiOperationsController",
        "attachmentObservationController",
        "messageObservationController",
        "messageStatusObservationController",
        "groupRevisionHandler",
        "scheduledMessageController",
        "chatReminderController",
        "chatExportController",
        "identityVerificationController",
        "sessionCipherController",
        "messageLoadingController",
        "outgoingHydrationController",
        "groupCallController",
        "sessionTeardownController",
        "recipientId",
        "fileTransferController",
        "decryptStatus",
    )

    private val expectedInternalVars = setOf(
        "recordingMeterJob",
        "lastCapturePeerNotifyAt",
    )

    @Test
    fun `split deps files exist and respect line budgets`() {
        val facadeFile = File(chatDetailDir, "ChatDetailDeps.kt")
        assertTrue("Expected ChatDetailDeps.kt to exist", facadeFile.isFile)
        val facadeLines = facadeFile.readLines().size
        assertTrue("ChatDetailDeps.kt should stay under 150 lines, got $facadeLines", facadeLines < 150)

        allSplitClasses.forEach { className ->
            val file = File(chatDetailDir, "$className.kt")
            assertTrue("Expected $className.kt to exist", file.isFile)
            val lineCount = file.readLines().size
            assertTrue("$className.kt should stay under 400 lines, got $lineCount", lineCount < 400)
        }
    }

    @Test
    fun `split deps modules form a strict acyclic dependency graph`() {
        val allowedDeps = mapOf(
            "ChatDetailCoreDeps" to emptySet(),
            "ChatDetailAttachmentDeps" to setOf("ChatDetailCoreDeps"),
            "ChatDetailConversationDeps" to setOf("ChatDetailCoreDeps"),
            "ChatDetailGroupSecurityDeps" to setOf("ChatDetailCoreDeps"),
            "ChatDetailMessagingDeps" to setOf(
                "ChatDetailCoreDeps",
                "ChatDetailAttachmentDeps",
                "ChatDetailGroupSecurityDeps",
            ),
            "ChatDetailSessionDeps" to setOf(
                "ChatDetailCoreDeps",
                "ChatDetailMessagingDeps",
                "ChatDetailConversationDeps",
                "ChatDetailGroupSecurityDeps",
            ),
        )
        val allNodes = allSplitClasses + "ChatDetailDeps"
        allowedDeps.forEach { (owner, allowed) ->
            val code = stripComments(File(chatDetailDir, "$owner.kt").readText())
            val referenced = allNodes
                .filter { candidate -> candidate != owner }
                .filter { candidate -> Regex("""\b$candidate\b""").containsMatchIn(code) }
                .toSet()
            assertEquals("Unexpected dependencies in $owner", allowed, referenced)
        }
        val coreCode = stripComments(File(chatDetailDir, "ChatDetailCoreDeps.kt").readText())
        assertFalse(
            "ChatDetailCoreDeps must not depend on ChatDetailViewModel",
            Regex("""\bChatDetailViewModel\b""").containsMatchIn(coreCode),
        )
    }

    @Test
    fun `ChatDetailDeps preserves internal surface and ViewModel init order`() {
        val facadeCode = stripComments(File(chatDetailDir, "ChatDetailDeps.kt").readText())
        val valRegex = Regex("""(?m)^\s*internal val ([A-Za-z0-9_]+)\b""")
        val varRegex = Regex("""(?m)^\s*internal var ([A-Za-z0-9_]+)\b""")
        val actualVals = valRegex.findAll(facadeCode).map { it.groupValues[1] }.toSet()
        val actualVars = varRegex.findAll(facadeCode).map { it.groupValues[1] }.toSet()

        assertEquals(expectedInternalVals, actualVals)
        assertEquals(expectedInternalVars, actualVars)
        assertFalse("enqueueReadReceipt must stay hidden on ChatDetailDeps", "enqueueReadReceipt" in actualVals)

        val vmCode = stripComments(File(chatDetailDir, "ChatDetailViewModel.kt").readText())
        val uiStateIndex = vmCode.indexOf("internal val _uiState = MutableStateFlow(ChatDetailUiState())")
        val depsIndex = vmCode.indexOf("internal val deps = ChatDetailDeps(application, host = this)")
        assertTrue("Expected _uiState declaration in ChatDetailViewModel", uiStateIndex >= 0)
        assertTrue("Expected deps declaration in ChatDetailViewModel", depsIndex >= 0)
        assertTrue("_uiState must be declared before deps", uiStateIndex < depsIndex)
    }

    @Test
    fun `ChatDetailDeps forwards stable instances, mutators, live getters, and lazy delegates`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fakeMessageRepo = mockk<LocalMessageStore>(relaxed = true)
        val fakeChatRepo = mockk<ChatRepository>(relaxed = true)
        val firstCommandFacade = mockk<DefaultConversationCommandFacade>(relaxed = true)
        val secondCommandFacade = mockk<DefaultConversationCommandFacade>(relaxed = true)
        var commandFacadeCalls = 0

        mockkObject(
            AppDatabase.Companion,
            ChatDetailDataAccess,
            ChatDetailAccess,
            GroupDetailAccess,
            SignalProtocolAccess,
        )
        var viewModel: ChatDetailViewModel? = null
        try {
            every { AppDatabase.getInstance(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiConversationProfileSource(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiChatClassificationSource(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiEmotionReplySource(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiWeeklyReportSource(any()) } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.messageRepo() } returns fakeMessageRepo
            every { ChatDetailDataAccess.chatLockRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.secretTtlRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.messageSearchDao() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiSummaryRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiTaskRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.aiOperationRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.userRepo() } returns mockk(relaxed = true)
            every { ChatDetailDataAccess.chatRepo() } returns fakeChatRepo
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
            every { ChatDetailAccess.conversationCommandFacade() } answers {
                commandFacadeCalls += 1
                if (commandFacadeCalls == 1) firstCommandFacade else secondCommandFacade
            }
            every { GroupDetailAccess.groupMessagingCoordinator(any()) } returns mockk(relaxed = true)
            every { GroupDetailAccess.groupMembershipStore } returns mockk(relaxed = true)
            every { SignalProtocolAccess.protocol } returns mockk(relaxed = true)

            val createdViewModel = ChatDetailViewModel(app, SavedStateHandle())
            viewModel = createdViewModel
            val deps = createdViewModel.deps

            assertSame(fakeMessageRepo, deps.messageRepo)
            assertSame(fakeChatRepo, deps.chatRepo)
            assertSame(deps.aiBookkeeping, deps.aiBookkeeping)
            assertSame(deps.draftBookkeeping, deps.draftBookkeeping)
            assertSame(deps.readReceiptBookkeeping, deps.readReceiptBookkeeping)
            assertSame(deps.liveLocationBookkeeping, deps.liveLocationBookkeeping)
            assertSame(deps.attachmentPreparationJobs, deps.attachmentPreparationJobs)
            assertSame(deps.inlineSendCompletions, deps.inlineSendCompletions)
            assertSame(deps.timelineStateController, deps.timelineStateController)
            assertSame(deps.searchSelectionStateController, deps.searchSelectionStateController)
            assertSame(deps.groupSecurityStateController, deps.groupSecurityStateController)
            assertSame(deps.mediaStateController, deps.mediaStateController)
            val callsBefore = commandFacadeCalls
            assertSame(if (callsBefore == 0) firstCommandFacade else secondCommandFacade, deps.commandFacade)
            assertSame(secondCommandFacade, deps.commandFacade)
            assertEquals(callsBefore + 2, commandFacadeCalls)

            val job = Job()
            try {
                deps.recordingMeterJob = job
                assertSame(job, deps.recordingMeterJob)
                assertSame(job, createdViewModel.recordingMeterJob)
                deps.recordingMeterJob = null
                assertNull(deps.recordingMeterJob)
                assertNull(createdViewModel.recordingMeterJob)
            } finally {
                job.cancel()
            }

            assertEquals(0L, deps.lastCapturePeerNotifyAt)
            deps.lastCapturePeerNotifyAt = 42_000L
            assertEquals(42_000L, deps.lastCapturePeerNotifyAt)
            deps.lastCapturePeerNotifyAt = 0L

            assertEquals("", deps.recipientId)
            createdViewModel._uiState.update { it.copy(contact = User(id = "peer-42", name = "peer")) }
            assertEquals("peer-42", deps.recipientId)

            val messagingDelegate = readField(deps, "messaging")
            val attachmentDelegate = readField(deps, "attachment")
            val messageGatewayLazy = readLazy(messagingDelegate, "messageGateway")
            val forwardLazy = readLazy(messagingDelegate, "conversationForwardCoordinator")
            val fileTransferLazy = readLazy(attachmentDelegate, "fileTransferController")
            val decryptStatusLazy = readLazy(messagingDelegate, "decryptStatus")

            assertFalse("messageGateway should stay lazy during init", messageGatewayLazy.isInitialized())
            assertFalse("conversationForwardCoordinator should stay lazy during init", forwardLazy.isInitialized())
            assertFalse("fileTransferController should stay lazy during init", fileTransferLazy.isInitialized())
            assertFalse("decryptStatus should stay lazy during init", decryptStatusLazy.isInitialized())
            verify(exactly = 0) { ChatDetailDataAccess.messageGateway(any(), any(), any()) }
            verify(exactly = 0) { ChatDetailDataAccess.attachmentTransferDao() }

            val firstDecryptStatus = deps.decryptStatus
            assertNotNull(firstDecryptStatus)
            assertTrue(decryptStatusLazy.isInitialized())
            assertSame(firstDecryptStatus, deps.decryptStatus)
        } finally {
            viewModel?.viewModelScope?.cancel()
            testScope.cancel()
            unmockkObject(
                SignalProtocolAccess,
                GroupDetailAccess,
                ChatDetailAccess,
                ChatDetailDataAccess,
                AppDatabase.Companion,
            )
        }
    }

    private fun readField(target: Any, name: String): Any {
        val field = target.javaClass.getDeclaredField(name)
        field.isAccessible = true
        return checkNotNull(field.get(target)) { "Field $name on ${target.javaClass.simpleName} was null" }
    }

    private fun readLazy(target: Any, propertyName: String): Lazy<*> {
        val field = target.javaClass.getDeclaredField("${propertyName}\$delegate")
        field.isAccessible = true
        return field.get(target) as Lazy<*>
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
