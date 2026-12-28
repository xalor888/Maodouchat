package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasStateDescription
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicMessageMeta
import com.maodouchat.domain.conversation.ChatTopicReadState
import com.maodouchat.domain.conversation.ChatTopicStoreData
import com.maodouchat.domain.conversation.ChatTopicSummary
import com.maodouchat.domain.conversation.ChatTopicUnreadInfo
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.network.api.ChatTopicsSnapshot
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h1600dp")
class ChatDetailTopicsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `action sheet places view in topic after view replies and triggers callback`() {
        var viewedTopic = false
        var assignedTopic = false
        val topic = ChatTopic(id = "t1", title = "Release", iconEmoji = "📢")
        val message = Message(
            id = "m-topic",
            chatId = "c1",
            senderId = "u1",
            content = "Ship checklist",
            type = MessageType.TEXT,
            timestamp = System.currentTimeMillis(),
            status = MessageStatus.SENT,
        )
        val state = ChatDetailUiState(
            currentUserId = "u1",
            chatIsGroup = true,
            myMemberRole = "OWNER",
            aiEnabled = true,
            replyCounts = mapOf("m-topic" to 3),
        )
        compose.setContent {
            MaterialTheme {
                ChatDetailMessageActionsSheet(
                    onMessageToActionsDismiss = {},
                    chatCopiedMsg = "copied",
                    chatTranslationCopiedMsg = "translation copied",
                    chatTranscriptCopiedMsg = "transcript copied",
                    chatClipboardMessageLabel = "message",
                    chatClipboardTranslationLabel = "translation",
                    chatClipboardTranscriptLabel = "transcript",
                    chatAiSurfacesVisible = true,
                    message = message,
                    state = state,
                    viewModel = mockk(relaxed = true),
                    context = context,
                    senderName = "Alice",
                    onMessageToActions = {},
                    onMessageToDelete = {},
                    onMessageToRevoke = {},
                    onMessagesToForward = {},
                    onMessageToEdit = {},
                    onMessageToRemind = {},
                    onMessageToTranslate = {},
                    onMessageToReport = {},
                    onMessageForReadReceipts = {},
                    onMessageToAnalyzeImage = {},
                    onMessageToAnalyzeFile = {},
                    onMessageToInfo = {},
                    onEditDraft = {},
                    onReplyTarget = {},
                    onSelectedMessageIds = {},
                    currentTopic = topic,
                    onViewInTopic = { viewedTopic = true },
                    onAssignTopic = { assignedTopic = true },
                )
            }
        }
        compose.waitForIdle()

        fun topOf(resId: Int): Float =
            compose.onNodeWithText(context.getString(resId)).getUnclippedBoundsInRoot().top.value

        val orderedTops = listOf(
            topOf(R.string.message_reply),
            topOf(R.string.chat_view_replies),
            topOf(R.string.chat_view_in_topic),
            topOf(R.string.chat_message_pin),
            topOf(R.string.chat_translate),
            topOf(R.string.chat_edit),
            topOf(R.string.chat_copy),
            topOf(R.string.chat_forward),
            topOf(R.string.chat_topic_move_to),
            topOf(R.string.chat_revoke),
            topOf(R.string.chat_delete),
        )
        assertTrue(orderedTops.zipWithNext().all { (first, second) -> first < second })

        compose.onNodeWithText(context.getString(R.string.chat_view_in_topic)).performClick()
        assertTrue(viewedTopic)
        assertEquals(false, assignedTopic)
    }

    @Test
    fun `topics sheet renders summaries and triggers management actions`() {
        var openedId: String? = null
        var pinnedId: String? = null
        var closedId: String? = null
        var deletedId: String? = null
        var created = false
        val pinned = ChatTopic(id = "t1", title = "Pinned", iconEmoji = "📌", isPinned = true)
        val closed = ChatTopic(id = "t2", title = "Archive", iconEmoji = "📋", isClosed = true)
        compose.setContent {
            MaterialTheme {
                ChatTopicsSheet(
                    summaries = listOf(
                        ChatTopicSummary(pinned, messageCount = 2, latestMessagePreview = "Latest note"),
                        ChatTopicSummary(closed, messageCount = 0),
                    ),
                    onDismiss = {},
                    onOpenTopic = { openedId = it },
                    onCreateTopic = { created = true },
                    onEditTopic = {},
                    onTogglePin = { pinnedId = it },
                    onToggleClosed = { closedId = it },
                    onDeleteTopic = { deletedId = it },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Latest note").assertExists()
        compose.onNodeWithText("Pinned").performClick()
        assertEquals("t1", openedId)
        compose.onAllNodesWithContentDescription(context.getString(R.string.chat_more))[0].performClick()
        compose.onNodeWithText(context.getString(R.string.chat_topic_unpin)).performClick()
        assertEquals("t1", pinnedId)
        compose.onAllNodesWithContentDescription(context.getString(R.string.chat_more))[1].performClick()
        compose.onNodeWithText(context.getString(R.string.chat_topic_reopen)).performClick()
        assertEquals("t2", closedId)
        compose.onAllNodesWithText(context.getString(R.string.chat_topic_create)).assertCountEquals(1)
        compose.onNodeWithText(context.getString(R.string.chat_topic_create)).performClick()
        assertTrue(created)
        compose.onAllNodesWithText("Archive").assertCountEquals(1)
        compose.onAllNodesWithText("Pinned").assertCountEquals(1)
        compose.onAllNodesWithText(context.getString(R.string.chat_topic_closed_badge)).assertCountEquals(0)
        compose.onNodeWithContentDescription(context.getString(R.string.chat_topic_closed_badge)).assertExists()
        assertNull(deletedId)
    }

    @Test
    fun `topic picker assigns, unassigns, and offers creating a new topic`() {
        val assigned = mutableListOf<String?>()
        var createdNew = false
        val alpha = ChatTopic(id = "t1", title = "Alpha", iconEmoji = "💬")
        val beta = ChatTopic(id = "t2", title = "Beta", iconEmoji = "📌")
        compose.setContent {
            MaterialTheme {
                ChatTopicPickerDialog(
                    topics = listOf(alpha, beta),
                    currentTopicId = "t1",
                    hasDirectAssignment = true,
                    onAssign = { assigned += it },
                    onCreateNew = { createdNew = true },
                    onDismiss = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Beta").performClick()
        compose.onNodeWithText(context.getString(R.string.chat_topic_remove_from_topic)).performClick()
        compose.onNodeWithText(context.getString(R.string.chat_topic_create)).performClick()
        assertEquals(listOf("t2", null), assigned)
        assertTrue(createdNew)
    }

    @Test
    fun `topic editor shows validation error and submits new icon and title`() {
        var savedPair: Pair<String, String>? = null
        var cleared = false
        compose.setContent {
            MaterialTheme {
                ChatTopicEditorDialog(
                    initialTopic = null,
                    error = ChatTopicValidationError.DUPLICATE_TITLE,
                    onClearError = { cleared = true },
                    onSave = { title, icon -> savedPair = title to icon },
                    onDismiss = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.chat_topic_error_duplicate)).assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_topic_title_label)).performTextInput("Backend")
        compose.waitForIdle()
        assertTrue(cleared)
        compose.onNodeWithText("💡").performClick()
        compose.onNodeWithText(context.getString(R.string.common_save)).performClick()
        assertEquals("Backend" to "💡", savedPair)
    }

    @Test
    fun `topic view shows direct and inherited messages and limits unassign button`() {
        var jumpedId: String? = null
        var unassignedId: String? = null
        val topic = ChatTopic(id = "t1", title = "Specs", iconEmoji = "💡", isClosed = true)
        val root = Message(id = "m1", chatId = "c1", senderId = "u1", content = "Main spec", timestamp = 1_000L)
        val reply = Message(
            id = "m2",
            chatId = "c1",
            senderId = "u2",
            content = "Follow-up reply",
            meta = MessageMeta(replyToId = "m1"),
            timestamp = 2_000L,
        )
        compose.setContent {
            MaterialTheme {
                ChatDetailTopicView(
                    topic = topic,
                    messages = listOf(root, reply),
                    directAssignedMessageIds = setOf("m1"),
                    currentUserId = "u1",
                    resolveSenderName = { "Bob" },
                    onClose = {},
                    onEditTopic = {},
                    onJumpToMessage = { jumpedId = it },
                    onUnassignMessage = { unassignedId = it },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.chat_topic_closed_banner)).assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_topic_inherited_reply_cd)).assertExists()
        compose.onNodeWithText("Follow-up reply").performClick()
        assertEquals("m2", jumpedId)
        compose.onNodeWithContentDescription(context.getString(R.string.chat_topic_remove_from_topic)).performClick()
        assertEquals("m1", unassignedId)
    }

    @Test
    fun `topic state ignores stale async load and clears active view on delete`() {
        var persisted: ChatTopicStoreData? = null
        var nextId = 1
        val state = ChatDetailTopicState(
            persist = { persisted = it },
            nowMs = { 100L },
            idGenerator = { "topic-${nextId++}" },
        )
        val initialVersion = state.mutationVersion
        state.openCreateTopic(assignMessageId = "m-seed")
        val created = state.saveTopic("Launch", "🚀")
        assertTrue(created.isSuccess)
        assertEquals("topic-1", persisted?.messageTopicIds?.get("m-seed"))

        state.applyLoadedData(ChatTopicStoreData(), expectedVersion = initialVersion)
        assertEquals(1, state.data.topics.size)

        state.openTopic("topic-1")
        assertEquals("topic-1", state.activeTopicId)
        state.deleteTopic("topic-1")
        assertNull(state.activeTopicId)
        assertTrue(state.data.isEmpty)
    }

    @Test
    fun `synced member sheet hides management controls and shows permission hints`() {
        val open = ChatTopic(id = "t-open", title = "Open", iconEmoji = "💬", isClosed = false)
        val closed = ChatTopic(id = "t-closed", title = "Closed", iconEmoji = "📋", isClosed = true)
        compose.setContent {
            MaterialTheme {
                ChatTopicsSheet(
                    summaries = listOf(
                        ChatTopicSummary(open, messageCount = 1),
                        ChatTopicSummary(closed, messageCount = 0),
                    ),
                    onDismiss = {},
                    onOpenTopic = {},
                    onCreateTopic = {},
                    onEditTopic = {},
                    onTogglePin = {},
                    onToggleClosed = {},
                    onDeleteTopic = {},
                    isSyncedGroup = true,
                    canManageTopics = false,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.chat_topics_synced_hint)).assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_topics_member_hint)).assertExists()
        compose.onAllNodesWithText(context.getString(R.string.chat_topic_create)).assertCountEquals(0)
        compose.onAllNodesWithContentDescription(context.getString(R.string.chat_more)).assertCountEquals(0)
    }

    @Test
    fun `synced member picker hides create and remove and disables closed topics`() {
        val assigned = mutableListOf<String?>()
        val open = ChatTopic(id = "t-open", title = "Open", iconEmoji = "💬", isClosed = false)
        val closed = ChatTopic(id = "t-closed", title = "Closed", iconEmoji = "📋", isClosed = true)
        compose.setContent {
            MaterialTheme {
                ChatTopicPickerDialog(
                    topics = listOf(open, closed),
                    currentTopicId = null,
                    hasDirectAssignment = true,
                    onAssign = { assigned += it },
                    onCreateNew = {},
                    onDismiss = {},
                    canCreateNew = false,
                    canRemoveCurrent = false,
                    isTopicSelectable = { !it.isClosed },
                )
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText(context.getString(R.string.chat_topic_create)).assertCountEquals(0)
        compose.onAllNodesWithText(context.getString(R.string.chat_topic_remove_from_topic)).assertCountEquals(0)
        compose.onNodeWithText("Closed").performClick()
        assertTrue(assigned.isEmpty())
        compose.onNodeWithText("Open").performClick()
        assertEquals(listOf("t-open"), assigned)
    }

    @Test
    fun `synced topic state applies snapshot permissions and blocks member management mutations`() = runTest {
        var persisted: ChatTopicStoreData? = null
        val syncedTopic = ChatTopic(id = "t-srv", title = "Roadmap", iconEmoji = "📌", isPinned = true, updatedAtMs = 500L)
        val gateway = object : ChatTopicSyncGateway {
            override suspend fun getTopics(): Result<ChatTopicsSnapshot> = Result.success(
                ChatTopicsSnapshot(
                    data = ChatTopicStoreData(
                        topics = listOf(syncedTopic),
                        messageTopicIds = mapOf("m-own" to "t-srv"),
                    ),
                    canManageTopics = false,
                    canAssignOwnMessages = true,
                    serverTimeMs = 500L,
                ),
            )
            override suspend fun createTopic(title: String, iconEmoji: String): Result<ChatTopic> =
                Result.failure(AssertionError("member cannot create topic"))
            override suspend fun updateTopic(
                topicId: String,
                title: String?,
                iconEmoji: String?,
                isPinned: Boolean?,
                isClosed: Boolean?,
            ): Result<ChatTopic> = Result.failure(AssertionError("member cannot update topic"))
            override suspend fun deleteTopic(topicId: String): Result<Boolean> =
                Result.failure(AssertionError("member cannot delete topic"))
            override suspend fun assignMessage(messageId: String, topicId: String?): Result<Long> =
                Result.success(600L)
        }
        val state = ChatDetailTopicState(
            persist = { persisted = it },
            isSyncedGroup = true,
            syncGateway = gateway,
            scope = this,
            ownerUserIdProvider = { "u1" },
            isSessionActive = { it == "u1" },
            myMemberRoleProvider = { "MEMBER" },
            isMutedProvider = { false },
        )
        val snapshot = gateway.getTopics().getOrThrow()
        state.applySyncedSnapshot(snapshot, expectedVersion = state.mutationVersion, expectedUserId = "u1")
        assertFalse(state.canManageTopics)
        assertEquals(listOf("t-srv"), state.data.topics.map { it.id })
        assertEquals("t-srv", persisted?.messageTopicIds?.get("m-own"))

        state.openCreateTopic()
        assertFalse(state.showEditorDialog)
        assertEquals(ChatTopicValidationError.FORBIDDEN, state.actionError)

        val ownMessage = Message(id = "m-own", chatId = "g1", senderId = "u1", content = "Hi")
        val otherMessage = Message(id = "m-other", chatId = "g1", senderId = "u2", content = "Yo")
        assertTrue(state.canAssignMessage(ownMessage))
        assertFalse(state.canAssignMessage(otherMessage))

        state.applySyncedSnapshot(
            snapshot.copy(data = ChatTopicStoreData(), canManageTopics = true, canAssignOwnMessages = true),
            expectedVersion = state.mutationVersion,
            expectedUserId = "u2",
        )
        assertEquals(1, state.data.topics.size)
        assertFalse(state.canManageTopics)
    }

    @Test
    fun `topic view sends directly, retains draft on rejection, and renders retry for failed own message`() {
        val sentBodies = mutableListOf<String>()
        val retriedIds = mutableListOf<String>()
        var acceptSend = false
        val topic = ChatTopic(id = "t1", title = "Release", iconEmoji = "📢")
        val failed = Message(
            id = "m_failed",
            chatId = "g1",
            senderId = "u1",
            content = "Retry me",
            status = MessageStatus.FAILED,
            meta = MessageMeta(topicId = "t1"),
            timestamp = 1_000L,
        )
        val sending = Message(
            id = "m_sending",
            chatId = "g1",
            senderId = "u1",
            content = "In flight",
            status = MessageStatus.SENDING,
            meta = MessageMeta(topicId = "t1"),
            timestamp = 2_000L,
        )
        compose.setContent {
            MaterialTheme {
                ChatDetailTopicView(
                    topic = topic,
                    messages = listOf(failed, sending),
                    directAssignedMessageIds = emptySet(),
                    currentUserId = "u1",
                    resolveSenderName = { "Alice" },
                    onClose = {},
                    onEditTopic = {},
                    onJumpToMessage = {},
                    onUnassignMessage = {},
                    canSendInTopic = true,
                    sendWarning = "Send blocked",
                    onSendMessage = { body ->
                        sentBodies += body
                        acceptSend
                    },
                    onRetryMessage = { retriedIds += it },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Send blocked").assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_topic_message_failed)).assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_topic_message_sending)).assertExists()

        val hint = context.getString(R.string.chat_topic_send_hint)
        compose.onNodeWithContentDescription(hint).performTextInput("Hello topic")
        compose.onNodeWithContentDescription(context.getString(R.string.chat_send)).performClick()
        compose.waitForIdle()
        assertEquals(listOf("Hello topic"), sentBodies)
        compose.onNodeWithText("Hello topic").assertExists()

        acceptSend = true
        compose.onNodeWithContentDescription(hint).performTextInput("!")
        compose.onNodeWithContentDescription(context.getString(R.string.chat_send)).performClick()
        compose.waitForIdle()
        assertEquals(listOf("Hello topic", "Hello topic!"), sentBodies)
        compose.onAllNodesWithText("Hello topic!").assertCountEquals(0)

        compose.onNodeWithContentDescription(context.getString(R.string.chat_topic_retry_send)).performClick()
        assertEquals(listOf("m_failed"), retriedIds)
    }

    @Test
    fun `topic view disables composer when muted or closed for member`() {
        val closedTopic = ChatTopic(id = "t_closed", title = "Archive", iconEmoji = "📋", isClosed = true)
        compose.setContent {
            MaterialTheme {
                ChatDetailTopicView(
                    topic = closedTopic,
                    messages = emptyList(),
                    directAssignedMessageIds = emptySet(),
                    currentUserId = "u1",
                    resolveSenderName = { "Alice" },
                    onClose = {},
                    onEditTopic = {},
                    onJumpToMessage = {},
                    onUnassignMessage = {},
                    canManageTopics = false,
                    canSendInTopic = false,
                    isMuted = true,
                    onSendMessage = { true },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.chat_topic_closed_banner)).assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_topic_muted_send_banner)).assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_topic_send_disabled_muted)).assertExists()
    }

    @Test
    fun `topic state handles send confirmation, failure codes, and mute permission guards`() = runTest {
        val topic = ChatTopic(id = "t1", title = "General", isClosed = false, updatedAtMs = 10L)
        val closed = ChatTopic(id = "t2", title = "Closed", isClosed = true, updatedAtMs = 20L)
        val snapshot = ChatTopicsSnapshot(
            data = ChatTopicStoreData(topics = listOf(topic, closed)),
            canManageTopics = false,
            canAssignOwnMessages = false,
            serverTimeMs = 30L,
        )
        val state = ChatDetailTopicState(
            isSyncedGroup = true,
            ownerUserIdProvider = { "u1" },
            isSessionActive = { it == "u1" },
            myMemberRoleProvider = { "MEMBER" },
            isMutedProvider = { false },
        )
        state.applySyncedSnapshot(snapshot, expectedVersion = state.mutationVersion, expectedUserId = "u1")
        assertTrue(state.isEffectivelyMuted)
        assertFalse(state.canSendInTopic(topic))
        assertEquals(ChatTopicValidationError.MUTED, state.blockedSendError(topic))

        state.applyConfirmedMessageAssignment("m_sent", "t1", 100L)
        assertEquals("t1", state.data.messageTopicIds["m_sent"])
        state.applyTopicSendFailure(403, "SENDER_MUTED")
        assertEquals(ChatTopicValidationError.MUTED, state.actionError)
        state.applyTopicSendFailure(403, "TOPIC_CLOSED")
        assertEquals(ChatTopicValidationError.TOPIC_CLOSED, state.actionError)
        assertEquals(ChatTopicValidationError.MUTED, state.blockedSendError(closed))
    }

    @Test
    fun `topics sheet shows unread pill, dot, filter, mark all read, and member read action`() {
        val markedReadIds = mutableListOf<String>()
        val markedUnreadIds = mutableListOf<String>()
        var markAllClicked = false
        val unreadTopic = ChatTopic(id = "t-unread", title = "Alerts", iconEmoji = "📢", updatedAtMs = 200L)
        val dotTopic = ChatTopic(id = "t-dot", title = "Design", iconEmoji = "💡", updatedAtMs = 150L)
        val readTopic = ChatTopic(id = "t-read", title = "Notes", iconEmoji = "📋", updatedAtMs = 100L)
        compose.setContent {
            MaterialTheme {
                ChatTopicsSheet(
                    summaries = listOf(
                        ChatTopicSummary(unreadTopic, messageCount = 3, latestMessagePreview = "New alert", unreadCount = 3),
                        ChatTopicSummary(dotTopic, messageCount = 1, latestMessagePreview = "Check mock", isMarkedUnread = true),
                        ChatTopicSummary(readTopic, messageCount = 2, latestMessagePreview = "All caught up"),
                    ),
                    onDismiss = {},
                    onOpenTopic = {},
                    onCreateTopic = {},
                    onEditTopic = {},
                    onTogglePin = {},
                    onToggleClosed = {},
                    onDeleteTopic = {},
                    isSyncedGroup = true,
                    canManageTopics = false,
                    onMarkTopicRead = { markedReadIds += it },
                    onMarkTopicUnread = { markedUnreadIds += it },
                    onMarkAllRead = { markAllClicked = true },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("3").assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_topic_unread_dot_cd)).assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_topics_mark_all_read)).performClick()
        assertTrue(markAllClicked)

        compose.onNodeWithText("${context.getString(R.string.chat_topics_filter_unread)} 2").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Alerts").assertExists()
        compose.onNodeWithText("Design").assertExists()
        compose.onAllNodesWithText("Notes").assertCountEquals(0)

        compose.onAllNodesWithContentDescription(context.getString(R.string.chat_more))[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.chat_topic_mark_read)).performClick()
        assertEquals(listOf("t-unread"), markedReadIds)
    }

    @Test
    fun `topic view renders anchored unread divider, auto-reads confirmed message, and supports mark unread`() {
        val readCalls = mutableListOf<Triple<String?, Long, Boolean>>()
        var markUnreadCalls = 0
        val topic = ChatTopic(id = "t1", title = "Release", iconEmoji = "📢")
        val m1 = Message(id = "m1", chatId = "g1", senderId = "u2", content = "Old", timestamp = 100L, status = MessageStatus.SENT)
        val m2 = Message(id = "m2", chatId = "g1", senderId = "u2", content = "Fresh", timestamp = 200L, status = MessageStatus.SENT)
        compose.setContent {
            MaterialTheme {
                ChatDetailTopicView(
                    topic = topic,
                    messages = listOf(m1, m2),
                    directAssignedMessageIds = setOf("m1", "m2"),
                    currentUserId = "u1",
                    resolveSenderName = { "Bob" },
                    onClose = {},
                    onEditTopic = {},
                    onJumpToMessage = {},
                    onUnassignMessage = {},
                    entryUnreadInfo = ChatTopicUnreadInfo(unreadCount = 1, firstUnreadMessageId = "m2"),
                    liveUnreadCount = 1,
                    isMarkedUnread = false,
                    onMarkRead = { messageId, timestampMs, clearSuppress ->
                        readCalls += Triple(messageId, timestampMs, clearSuppress)
                    },
                    onMarkUnread = { markUnreadCalls++ },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(
            context.resources.getQuantityString(R.plurals.chat_topic_unread_divider, 1, 1),
        ).assertExists()
        assertTrue(readCalls.any { it.first == "m2" && it.second == 200L && !it.third })
        assertEquals(0, markUnreadCalls)
    }

    @Test
    fun `topic state protects in-flight read state against stale snapshot and applies WS read sync`() = runTest {
        val topic = ChatTopic(id = "t1", title = "General", updatedAtMs = 100L)
        val initialSnapshot = ChatTopicsSnapshot(
            data = ChatTopicStoreData(
                topics = listOf(topic),
                messageTopicIds = mapOf("m1" to "t1", "m2" to "t1"),
                messageMetaById = mapOf(
                    "m1" to ChatTopicMessageMeta(senderUserId = "u2", serverTimestampMs = 100L),
                    "m2" to ChatTopicMessageMeta(senderUserId = "u2", serverTimestampMs = 200L),
                ),
                readStates = mapOf(
                    "t1" to ChatTopicReadState(
                        topicId = "t1",
                        lastReadMessageId = "m1",
                        lastReadTimestampMs = 100L,
                        unreadCount = 1,
                        firstUnreadMessageId = "m2",
                        updatedAtMs = 100L,
                    ),
                ),
            ),
            canManageTopics = false,
            canAssignOwnMessages = true,
            serverTimeMs = 200L,
        )
        val gateway = object : ChatTopicSyncGateway {
            override suspend fun getTopics(): Result<ChatTopicsSnapshot> = Result.success(initialSnapshot)
            override suspend fun createTopic(title: String, iconEmoji: String): Result<ChatTopic> = error("unused")
            override suspend fun updateTopic(
                topicId: String,
                title: String?,
                iconEmoji: String?,
                isPinned: Boolean?,
                isClosed: Boolean?,
            ): Result<ChatTopic> = error("unused")
            override suspend fun deleteTopic(topicId: String): Result<Boolean> = error("unused")
            override suspend fun assignMessage(messageId: String, topicId: String?): Result<Long> = error("unused")
            override suspend fun updateTopicReadState(
                topicId: String,
                lastReadMessageId: String?,
                markedUnread: Boolean,
            ): Result<ChatTopicReadState> = Result.success(
                ChatTopicReadState(
                    topicId = topicId,
                    lastReadMessageId = lastReadMessageId ?: "m2",
                    lastReadTimestampMs = 200L,
                    markedUnread = markedUnread,
                    unreadCount = 0,
                    firstUnreadMessageId = null,
                    updatedAtMs = if (markedUnread) 300L else 250L,
                ),
            )
        }
        val state = ChatDetailTopicState(
            isSyncedGroup = true,
            syncGateway = gateway,
            scope = this,
            ownerUserIdProvider = { "u1" },
            isSessionActive = { it == "u1" },
            myMemberRoleProvider = { "MEMBER" },
        )
        state.applySyncedSnapshot(initialSnapshot, state.mutationVersion, "u1")
        val preMutationReadVersions = state.snapshotReadVersions()
        state.openTopic("t1")
        assertEquals(1, state.entryUnreadFor("t1")?.unreadCount)

        state.markTopicRead("t1", lastReadMessageId = "m2", lastReadTimestampMs = 200L)
        testScheduler.advanceUntilIdle()
        assertEquals("m2", state.data.readStates["t1"]?.lastReadMessageId)
        assertEquals(0, state.data.readStates["t1"]?.unreadCount)

        state.applySyncedSnapshot(initialSnapshot, state.mutationVersion, "u1", preMutationReadVersions)
        assertEquals("m2", state.data.readStates["t1"]?.lastReadMessageId)
        assertEquals(0, state.data.readStates["t1"]?.unreadCount)

        state.markTopicUnread("t1", closeIfActive = true)
        testScheduler.advanceUntilIdle()
        assertNull(state.activeTopicId)
        assertTrue(state.data.readStates["t1"]?.markedUnread == true)
        assertEquals("t1", state.suppressAutoReadTopicId)

        state.applySyncedReadState(
            ChatTopicReadState(
                topicId = "t1",
                lastReadMessageId = "m2",
                lastReadTimestampMs = 200L,
                markedUnread = false,
                unreadCount = 0,
                firstUnreadMessageId = null,
                updatedAtMs = 400L,
            ),
            expectedUserId = "u1",
        )
        assertFalse(state.data.readStates["t1"]?.markedUnread == true)
    }

    @Test
    fun `topics sheet handles filtered unread empty state and mark unread action`() {
        val markedUnreadIds = mutableListOf<String>()
        val unreadTopic = ChatTopic(id = "t-unread", title = "Alerts", iconEmoji = "📢", updatedAtMs = 200L)
        val readTopic = ChatTopic(id = "t-read", title = "Notes", iconEmoji = "📋", updatedAtMs = 100L)
        var summaries by mutableStateOf(
            listOf(
                ChatTopicSummary(unreadTopic, messageCount = 1, latestMessagePreview = "New alert", unreadCount = 1),
                ChatTopicSummary(readTopic, messageCount = 2, latestMessagePreview = "All caught up"),
            ),
        )
        compose.setContent {
            MaterialTheme {
                ChatTopicsSheet(
                    summaries = summaries,
                    onDismiss = {},
                    onOpenTopic = {},
                    onCreateTopic = {},
                    onEditTopic = {},
                    onTogglePin = {},
                    onToggleClosed = {},
                    onDeleteTopic = {},
                    isSyncedGroup = true,
                    canManageTopics = false,
                    onMarkTopicRead = {},
                    onMarkTopicUnread = { markedUnreadIds += it },
                )
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription(context.getString(R.string.chat_more))[1].performClick()
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.chat_topic_mark_unread)).performClick()
        assertEquals(listOf("t-read"), markedUnreadIds)

        compose.onNodeWithText("${context.getString(R.string.chat_topics_filter_unread)} 1").performClick()
        compose.waitForIdle()
        summaries = listOf(
            ChatTopicSummary(unreadTopic, messageCount = 1, latestMessagePreview = "New alert", unreadCount = 0),
            ChatTopicSummary(readTopic, messageCount = 2, latestMessagePreview = "All caught up"),
        )
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.chat_topics_filter_unread_empty)).assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_topics_show_all)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Alerts").assertExists()
        compose.onNodeWithText("Notes").assertExists()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `topic state rolls back failed read and mark all read without clobbering newer mutations`() = runTest {
        val firstTopic = ChatTopic(id = "t1", title = "General", updatedAtMs = 100L)
        val secondTopic = ChatTopic(id = "t2", title = "Ops", updatedAtMs = 110L)
        val firstInitialRead = ChatTopicReadState(
            topicId = "t1",
            lastReadMessageId = "m1",
            lastReadTimestampMs = 100L,
            unreadCount = 1,
            firstUnreadMessageId = "m2",
            updatedAtMs = 100L,
        )
        val secondInitialRead = ChatTopicReadState(
            topicId = "t2",
            lastReadMessageId = "m10",
            lastReadTimestampMs = 100L,
            unreadCount = 1,
            firstUnreadMessageId = "m11",
            updatedAtMs = 100L,
        )
        val snapshot = ChatTopicsSnapshot(
            data = ChatTopicStoreData(
                topics = listOf(firstTopic, secondTopic),
                messageTopicIds = mapOf("m1" to "t1", "m2" to "t1", "m10" to "t2", "m11" to "t2"),
                messageMetaById = mapOf(
                    "m1" to ChatTopicMessageMeta(senderUserId = "u2", serverTimestampMs = 100L),
                    "m2" to ChatTopicMessageMeta(senderUserId = "u2", serverTimestampMs = 200L),
                    "m10" to ChatTopicMessageMeta(senderUserId = "u2", serverTimestampMs = 100L),
                    "m11" to ChatTopicMessageMeta(senderUserId = "u2", serverTimestampMs = 200L),
                ),
                readStates = mapOf("t1" to firstInitialRead, "t2" to secondInitialRead),
            ),
            canManageTopics = true,
            canAssignOwnMessages = true,
            serverTimeMs = 200L,
        )
        var markReadGate: CompletableDeferred<Result<ChatTopicReadState>>? = null
        var markAllGate: CompletableDeferred<Result<List<ChatTopicReadState>>>? = null
        val gateway = object : ChatTopicSyncGateway {
            override suspend fun getTopics(): Result<ChatTopicsSnapshot> = Result.success(snapshot)
            override suspend fun createTopic(title: String, iconEmoji: String): Result<ChatTopic> = error("unused")
            override suspend fun updateTopic(
                topicId: String,
                title: String?,
                iconEmoji: String?,
                isPinned: Boolean?,
                isClosed: Boolean?,
            ): Result<ChatTopic> = error("unused")
            override suspend fun deleteTopic(topicId: String): Result<Boolean> = error("unused")
            override suspend fun assignMessage(messageId: String, topicId: String?): Result<Long> = error("unused")
            override suspend fun updateTopicReadState(
                topicId: String,
                lastReadMessageId: String?,
                markedUnread: Boolean,
            ): Result<ChatTopicReadState> {
                val pending = markReadGate
                if (!markedUnread && pending != null) {
                    return pending.await()
                }
                return if (markedUnread) {
                    Result.success(
                        ChatTopicReadState(
                            topicId = topicId,
                            lastReadMessageId = "m2",
                            lastReadTimestampMs = 200L,
                            markedUnread = true,
                            updatedAtMs = 300L,
                        ),
                    )
                } else {
                    Result.failure(IllegalStateException("network down"))
                }
            }
            override suspend fun markAllTopicsRead(): Result<List<ChatTopicReadState>> =
                markAllGate?.await() ?: Result.failure(IllegalStateException("network down"))
        }
        val state = ChatDetailTopicState(
            isSyncedGroup = true,
            syncGateway = gateway,
            scope = this,
            ownerUserIdProvider = { "u1" },
            isSessionActive = { it == "u1" },
        )
        state.applySyncedSnapshot(snapshot, state.mutationVersion, "u1")

        state.markTopicRead("t1", lastReadMessageId = "m2", lastReadTimestampMs = 200L)
        testScheduler.advanceUntilIdle()
        assertEquals(firstInitialRead, state.data.readStates["t1"])
        assertEquals(ChatTopicValidationError.NETWORK_ERROR, state.actionError)

        val staleReadFailure = CompletableDeferred<Result<ChatTopicReadState>>()
        markReadGate = staleReadFailure
        state.markTopicRead("t1", lastReadMessageId = "m2", lastReadTimestampMs = 200L)
        runCurrent()
        markReadGate = null
        state.markTopicUnread("t1")
        testScheduler.advanceUntilIdle()
        staleReadFailure.complete(Result.failure(IllegalStateException("stale failure")))
        testScheduler.advanceUntilIdle()
        assertTrue(state.data.readStates["t1"]?.markedUnread == true)

        val delayedMarkAllFailure = CompletableDeferred<Result<List<ChatTopicReadState>>>()
        markAllGate = delayedMarkAllFailure
        state.applySyncedSnapshot(snapshot, state.mutationVersion, "u1", state.snapshotReadVersions())
        state.markAllTopicsRead()
        runCurrent()
        state.markTopicUnread("t1")
        testScheduler.advanceUntilIdle()
        delayedMarkAllFailure.complete(Result.failure(IllegalStateException("batch failed")))
        testScheduler.advanceUntilIdle()
        assertTrue(state.data.readStates["t1"]?.markedUnread == true)
        assertEquals(secondInitialRead, state.data.readStates["t2"])
        assertEquals(ChatTopicValidationError.NETWORK_ERROR, state.actionError)
    }

    @Test
    fun `topic state handles synced crud lifecycle and explicit server assign override`() = runTest {
        val assignedCalls = mutableListOf<Pair<String, String?>>()
        val updatedCalls = mutableListOf<Triple<String, Boolean?, Boolean?>>()
        val deletedIds = mutableListOf<String>()
        val baseTopic = ChatTopic(id = "t-base", title = "Base", iconEmoji = "💬", updatedAtMs = 50L)
        val createdTopic = ChatTopic(id = "t-new", title = "Launch", iconEmoji = "🚀", updatedAtMs = 100L)
        val gateway = object : ChatTopicSyncGateway {
            override suspend fun getTopics(): Result<ChatTopicsSnapshot> = error("unused")
            override suspend fun createTopic(title: String, iconEmoji: String): Result<ChatTopic> =
                Result.success(createdTopic)
            override suspend fun updateTopic(
                topicId: String,
                title: String?,
                iconEmoji: String?,
                isPinned: Boolean?,
                isClosed: Boolean?,
            ): Result<ChatTopic> {
                updatedCalls += Triple(topicId, isPinned, isClosed)
                return Result.success(
                    createdTopic.copy(
                        id = topicId,
                        isPinned = isPinned ?: false,
                        isClosed = isClosed ?: false,
                        updatedAtMs = 150L,
                    ),
                )
            }
            override suspend fun deleteTopic(topicId: String): Result<Boolean> {
                deletedIds += topicId
                return Result.success(true)
            }
            override suspend fun assignMessage(messageId: String, topicId: String?): Result<Long> {
                assignedCalls += messageId to topicId
                return Result.success(120L)
            }
        }
        val state = ChatDetailTopicState(
            isSyncedGroup = true,
            syncGateway = gateway,
            scope = this,
            ownerUserIdProvider = { "u1" },
            isSessionActive = { it == "u1" },
            myMemberRoleProvider = { "OWNER" },
            isMutedProvider = { true },
        )
        state.applySyncedSnapshot(
            ChatTopicsSnapshot(
                data = ChatTopicStoreData(topics = listOf(baseTopic)),
                canManageTopics = true,
                canAssignOwnMessages = true,
                serverTimeMs = 60L,
            ),
            expectedVersion = state.mutationVersion,
            expectedUserId = "u1",
        )
        state.openCreateTopic(assignMessageId = "m-seed")
        state.saveTopic("Launch", "🚀")
        testScheduler.advanceUntilIdle()
        assertFalse(state.showEditorDialog)
        assertEquals(listOf("m-seed" to "t-new"), assignedCalls)
        assertEquals("t-new", state.data.messageTopicIds["m-seed"])

        state.togglePinned("t-new")
        testScheduler.advanceUntilIdle()
        state.toggleClosed("t-new")
        testScheduler.advanceUntilIdle()
        assertEquals(
            listOf(Triple("t-new", true, null), Triple("t-new", null, true)),
            updatedCalls,
        )

        state.openTopic("t-new")
        state.deleteTopic("t-new")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("t-new"), deletedIds)
        assertNull(state.activeTopicId)
        assertNull(state.entryUnreadFor("t-new"))

        val memberState = ChatDetailTopicState(
            isSyncedGroup = true,
            ownerUserIdProvider = { "u1" },
            isSessionActive = { it == "u1" },
            myMemberRoleProvider = { "MEMBER" },
            isMutedProvider = { true },
        )
        memberState.applySyncedSnapshot(
            ChatTopicsSnapshot(
                data = ChatTopicStoreData(topics = listOf(baseTopic)),
                canManageTopics = false,
                canAssignOwnMessages = true,
                serverTimeMs = 70L,
            ),
            expectedVersion = memberState.mutationVersion,
            expectedUserId = "u1",
        )
        val ownMessage = Message(id = "m1", chatId = "g1", senderId = "u1", content = "Hi")
        assertTrue(memberState.isEffectivelyMuted)
        assertTrue(memberState.canAssignMessage(ownMessage))
        assertTrue(memberState.canUnassignMessage(ownMessage, baseTopic))
    }

    @Test
    fun `topics sheet and state stay split into focused files`() {
        val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Repository root with settings.gradle.kts not found")
        val chatDetailDir = File(repoRoot, "app/src/main/java/com/maodouchat/ui/screen/chatdetail")
        val splitFiles = listOf(
            "ChatTopicsSheet.kt",
            "ChatTopicSummaryRow.kt",
            "ChatTopicDialogs.kt",
            "ChatDetailTopicState.kt",
            "ChatDetailTopicMutations.kt",
            "ChatDetailTopicReadState.kt",
            "ChatDetailTopicSync.kt",
            "ChatDetailTopicView.kt",
            "ChatDetailTopicViewState.kt",
            "ChatDetailTopicHeader.kt",
            "ChatDetailTopicMessageList.kt",
            "ChatDetailTopicComposer.kt",
        )
        splitFiles.forEach { fileName ->
            val file = File(chatDetailDir, fileName)
            assertTrue("Expected $fileName to exist", file.isFile)
            val lineCount = file.readLines().size
            assertTrue("$fileName should stay under 400 lines, got $lineCount", lineCount < 400)
        }
    }

    @Test
    fun `topic view state helpers compute scroll, auto read, and send hint consistently`() {
        val confirmed = Message(id = "m1", chatId = "g1", senderId = "u2", content = "ok", timestamp = 100L, status = MessageStatus.SENT)
        val sending = Message(id = "m2", chatId = "g1", senderId = "u1", content = "wait", timestamp = 200L, status = MessageStatus.SENDING)
        val failed = Message(id = "m3", chatId = "g1", senderId = "u1", content = "err", timestamp = 300L, status = MessageStatus.FAILED)
        val messages = listOf(confirmed, sending, failed)

        assertEquals("m1", messages.lastConfirmedTopicMessage()?.id)
        assertNull(listOf(sending, failed).lastConfirmedTopicMessage())
        assertNull(messages.lastConfirmedTopicMessage(endIndex = -1))

        assertNull(resolveTopicInitialScrollIndex(emptyList(), "m1"))
        assertEquals(1, resolveTopicInitialScrollIndex(messages, "m2"))
        assertEquals(2, resolveTopicInitialScrollIndex(messages, "missing"))
        assertEquals(0, resolveTopicInitialScrollIndex(messages, firstUnreadMessageId = "m2", targetMessageId = "m1"))
        assertEquals(1, resolveTopicInitialScrollIndex(messages, firstUnreadMessageId = "m2", targetMessageId = "missing"))
        assertEquals(2, resolveTopicInitialScrollIndex(messages, firstUnreadMessageId = "missing", targetMessageId = "missing"))
        assertTrue(shouldAutoScrollTopicList(previousCount = 2, currentCount = 3, isNearBottom = true))
        assertFalse(shouldAutoScrollTopicList(previousCount = 3, currentCount = 3, isNearBottom = true))
        assertFalse(shouldAutoScrollTopicList(previousCount = 2, currentCount = 3, isNearBottom = false))
        assertTrue(isTopicListNearBottom(messageCount = 0, lastVisibleIndex = -1, canScrollForward = true))
        assertTrue(isTopicListNearBottom(messageCount = 3, lastVisibleIndex = 1, canScrollForward = false))
        assertFalse(isTopicListNearBottom(messageCount = 3, lastVisibleIndex = 1, canScrollForward = true))

        assertEquals(TopicReadCursor("m1", 100L), resolveTopicAutoReadTarget(messages, lastVisibleIndex = 2, isMarkedUnread = false))
        assertNull(resolveTopicAutoReadTarget(listOf(sending), lastVisibleIndex = 0, isMarkedUnread = false))
        assertEquals(
            TopicReadCursor(null, 0L),
            resolveTopicAutoReadTarget(listOf(sending), lastVisibleIndex = 0, isMarkedUnread = true),
        )
        assertNull(resolveTopicAutoReadTarget(listOf(sending, failed), lastVisibleIndex = 0, isMarkedUnread = true))
        assertNull(resolveTopicAutoReadTarget(messages, lastVisibleIndex = -1, isMarkedUnread = true))

        assertEquals(
            R.string.chat_topic_send_disabled_blocked,
            resolveTopicSendHintResId(isBlocked = true, isMuted = true, canSendInTopic = false, isTopicClosed = true),
        )
        assertEquals(
            R.string.chat_topic_send_disabled_muted,
            resolveTopicSendHintResId(isBlocked = false, isMuted = true, canSendInTopic = false, isTopicClosed = true),
        )
        assertEquals(
            R.string.chat_topic_send_disabled_closed,
            resolveTopicSendHintResId(isBlocked = false, isMuted = false, canSendInTopic = false, isTopicClosed = true),
        )
        assertEquals(
            R.string.chat_topic_send_hint,
            resolveTopicSendHintResId(isBlocked = false, isMuted = false, canSendInTopic = true, isTopicClosed = true),
        )
    }

    @Test
    fun `topic navigation decision waits for load syncs once and falls back cleanly`() {
        val cachedData = ChatTopicStoreData(topics = listOf(ChatTopic(id = "t1", title = "Design")))
        val emptyData = ChatTopicStoreData()

        assertEquals(
            TopicNavigationDecision.None,
            resolveTopicNavigationDecision(
                targetTopicId = "   ",
                chatLoaded = true,
                initialLoadFailed = false,
                isSyncedGroup = true,
                currentUserId = "u1",
                localLoaded = true,
                topicData = emptyData,
                isSyncing = false,
                syncRequestedForTarget = false,
                syncCompletedSinceRequest = false,
                lastSyncSucceeded = null,
            ),
        )
        assertEquals(
            TopicNavigationDecision.Wait,
            resolveTopicNavigationDecision(
                targetTopicId = "t1",
                chatLoaded = false,
                initialLoadFailed = false,
                isSyncedGroup = false,
                currentUserId = "u1",
                localLoaded = true,
                topicData = emptyData,
                isSyncing = false,
                syncRequestedForTarget = false,
                syncCompletedSinceRequest = false,
                lastSyncSucceeded = null,
            ),
        )
        assertEquals(
            TopicNavigationDecision.Wait,
            resolveTopicNavigationDecision(
                targetTopicId = "t1",
                chatLoaded = true,
                initialLoadFailed = false,
                isSyncedGroup = true,
                currentUserId = "u1",
                localLoaded = false,
                topicData = cachedData,
                isSyncing = false,
                syncRequestedForTarget = false,
                syncCompletedSinceRequest = false,
                lastSyncSucceeded = null,
            ),
        )
        assertEquals(
            TopicNavigationDecision.OpenTopic("t1"),
            resolveTopicNavigationDecision(
                targetTopicId = "t1",
                chatLoaded = true,
                initialLoadFailed = false,
                isSyncedGroup = true,
                currentUserId = "u1",
                localLoaded = true,
                topicData = cachedData,
                isSyncing = false,
                syncRequestedForTarget = false,
                syncCompletedSinceRequest = false,
                lastSyncSucceeded = null,
            ),
        )
        assertEquals(
            TopicNavigationDecision.FallbackToChat(TopicNavigationFallbackReason.MISSING),
            resolveTopicNavigationDecision(
                targetTopicId = "t1",
                chatLoaded = true,
                initialLoadFailed = false,
                isSyncedGroup = false,
                currentUserId = "u1",
                localLoaded = true,
                topicData = emptyData,
                isSyncing = false,
                syncRequestedForTarget = false,
                syncCompletedSinceRequest = false,
                lastSyncSucceeded = null,
            ),
        )
        assertEquals(
            TopicNavigationDecision.RequestSync("t1"),
            resolveTopicNavigationDecision(
                targetTopicId = "t1",
                chatLoaded = true,
                initialLoadFailed = false,
                isSyncedGroup = true,
                currentUserId = "u1",
                localLoaded = true,
                topicData = emptyData,
                isSyncing = false,
                syncRequestedForTarget = false,
                syncCompletedSinceRequest = false,
                lastSyncSucceeded = null,
            ),
        )
        assertEquals(
            TopicNavigationDecision.Wait,
            resolveTopicNavigationDecision(
                targetTopicId = "t1",
                chatLoaded = true,
                initialLoadFailed = false,
                isSyncedGroup = true,
                currentUserId = "u1",
                localLoaded = true,
                topicData = emptyData,
                isSyncing = false,
                syncRequestedForTarget = true,
                syncCompletedSinceRequest = false,
                lastSyncSucceeded = null,
            ),
        )
        assertEquals(
            TopicNavigationDecision.FallbackToChat(TopicNavigationFallbackReason.SYNC_FAILED),
            resolveTopicNavigationDecision(
                targetTopicId = "t1",
                chatLoaded = true,
                initialLoadFailed = false,
                isSyncedGroup = true,
                currentUserId = "u1",
                localLoaded = true,
                topicData = emptyData,
                isSyncing = false,
                syncRequestedForTarget = true,
                syncCompletedSinceRequest = true,
                lastSyncSucceeded = false,
            ),
        )
        assertEquals(
            TopicNavigationDecision.FallbackToChat(TopicNavigationFallbackReason.MISSING),
            resolveTopicNavigationDecision(
                targetTopicId = "t1",
                chatLoaded = true,
                initialLoadFailed = false,
                isSyncedGroup = true,
                currentUserId = "u1",
                localLoaded = true,
                topicData = emptyData,
                isSyncing = false,
                syncRequestedForTarget = true,
                syncCompletedSinceRequest = true,
                lastSyncSucceeded = true,
            ),
        )
    }

    @Test
    fun `topic view highlights focused notification message and consumes it after delay`() {
        val topic = ChatTopic(id = "t1", title = "Design", iconEmoji = "🎨")
        val messages = listOf(
            Message(id = "m1", chatId = "g1", senderId = "u2", content = "Older", timestamp = 100L, status = MessageStatus.SENT),
            Message(id = "m2", chatId = "g1", senderId = "u2", content = "Target from notif", timestamp = 200L, status = MessageStatus.SENT),
        )
        var consumedId: String? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                ChatDetailTopicView(
                    topic = topic,
                    messages = messages,
                    directAssignedMessageIds = setOf("m1", "m2"),
                    currentUserId = "u1",
                    resolveSenderName = { "Bob" },
                    onClose = {},
                    onEditTopic = {},
                    onJumpToMessage = {},
                    onUnassignMessage = {},
                    focusMessageId = "m2",
                    onFocusMessageConsumed = { consumedId = it },
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        val focusedLabel = context.getString(R.string.chat_topic_focused_message_cd)
        compose.onAllNodes(hasStateDescription(focusedLabel), useUnmergedTree = true).assertCountEquals(1)
        assertNull(consumedId)

        compose.mainClock.advanceTimeBy(TOPIC_FOCUS_HIGHLIGHT_MS + 100L)
        compose.waitForIdle()

        assertEquals("m2", consumedId)
        compose.onAllNodes(hasStateDescription(focusedLabel), useUnmergedTree = true).assertCountEquals(0)
    }
}
