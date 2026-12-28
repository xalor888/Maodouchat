package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.User
import java.io.File
import java.io.IOException
import java.io.StringWriter
import java.io.Writer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ChatExportControllerTest {

    private val dispatcher = UnconfinedTestDispatcher()

    private val me = User(id = "user_me", name = "Me")
    private val peer = User(id = "u2", name = "U2")
    private val chat = Chat(id = "c1", participants = listOf(me, peer))

    private inner class Harness(
        initial: ChatDetailUiState,
        private val dispatcher: CoroutineDispatcher,
    ) {
        val uiState = MutableStateFlow(initial)
        val scopeJob = Job()
        val scope = CoroutineScope(dispatcher + scopeJob)

        var exportEnabled = true
        var ownerId: String? = "user_me"
        var token: String? = "valid_token"
        var sessionAllowed = true
        val sessionResponses = mutableListOf<Boolean>()
        var sessionGateCalls = 0
        // 默认给出「能力快照可用且普通未锁」的会话；null 专门用于验证 fail-closed。
        var secretCaps: ConversationPrivacyCapabilities? =
            ConversationPrivacyCapabilities(isSecretChat = false, isLocked = false)
        var recentMessages: List<Message> = emptyList()
        var recentThrows: Exception? = null
        val recentCalls = mutableListOf<Pair<String, Int>>()
        var writtenFile: File? = null
        var writeCalls = 0
        var writtenChatName: String? = null
        var writtenOwnerId: String? = null
        var writtenMessages: List<Message> = emptyList()
        var writtenSenderNames: List<String> = emptyList()
        var shareResult = true
        val sharedFiles = mutableListOf<File>()

        fun controller() = ChatExportController(
            getRecentMessages = { chatId, limit ->
                recentCalls += chatId to limit
                recentThrows?.let { throw it }
                recentMessages
            },
            uiState = uiState,
            textProvider = { key, _ -> "text_$key" },
            scope = scope,
            ioDispatcher = dispatcher,
            exportEnabled = { exportEnabled },
            currentUserId = { ownerId },
            sessionToken = { token },
            sessionMayContinue = { _ ->
                sessionGateCalls++
                if (sessionResponses.isNotEmpty()) sessionResponses.removeAt(0) else sessionAllowed
            },
            secretChatCapabilities = { secretCaps },
            maxMessages = 2000,
            formatVersion = 1,
            writeExportFile = { _, chatName, owner, messages, resolveSenderName, _ ->
                writeCalls++
                writtenChatName = chatName
                writtenOwnerId = owner
                writtenMessages = messages.toList()
                writtenSenderNames = writtenMessages.map { resolveSenderName(it.senderId) }
                writtenFile
            },
            shareExportFile = { file, _ -> sharedFiles += file; shareResult },
        )

        suspend fun settle() {
            scopeJob.children.forEach { it.join() }
        }
    }

    private fun state(
        chat: Chat? = this.chat,
        messages: List<Message> = emptyList(),
        isSecretChat: Boolean? = null,
        hasMoreOlderMessages: Boolean = false,
    ) = ChatDetailUiState(
        chat = chat,
        messages = messages,
        isSecretChat = isSecretChat,
        hasMoreOlderMessages = hasMoreOlderMessages,
    )

    private fun message(
        id: String,
        senderId: String = "user_me",
        content: String = "one",
        type: MessageType = MessageType.TEXT,
        timestamp: Long = 0L,
        status: MessageStatus = MessageStatus.SENT,
    ) = Message(
        id = id,
        chatId = "c1",
        senderId = senderId,
        content = content,
        type = type,
        timestamp = timestamp,
        status = status,
    )

    @Test
    fun exportChatAsJson_includesFormatVersionAndMessages() {
        val harness = Harness(state(messages = listOf(message("m1", content = "Export json test"))), dispatcher)

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"formatVersion\":1"))
        assertTrue(json.contains("\"chatId\":\"c1\""))
        assertTrue(json.contains("\"messageCount\":1"))
        assertTrue(json.contains("Export json test"))
    }

    @Test
    fun exportChatAsJson_blocksSecretChat() {
        val secretChat = Chat(id = "c_secret", isGroup = false, chatType = "SECRET")
        val harness = Harness(
            state(chat = secretChat, messages = listOf(message("m_sec", content = "Secret content")), isSecretChat = true),
            dispatcher
        )

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatAsJson_reportsEmptyWhenChatMissing() {
        val harness = Harness(state(chat = null), dispatcher)

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatAsJson_blocksWhenTokenBlank() {
        val harness = Harness(state(), dispatcher).apply { token = null }

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatAsJson_marksPartialWhenOlderMessagesRemain() {
        val harness = Harness(state(hasMoreOlderMessages = true), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"partial\":true"))
    }

    @Test
    fun exportChatAsJson_includesGroupNameForGroups() {
        val harness = Harness(state(chat = Chat(id = "g1", isGroup = true, groupName = "Fam")), dispatcher)

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"isGroup\":true"))
        assertTrue(json.contains("\"groupName\":\"Fam\""))
    }

    @Test
    fun exportChatAsJson_reportsEmptyWhenUserIdBlank() {
        val harness = Harness(state(), dispatcher).apply { ownerId = "" }

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatAsJson_reportsEmptyWhenUserIdMissing() {
        val harness = Harness(state(), dispatcher).apply { ownerId = null }

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatAsJson_blocksSecretChatByModelFlag() {
        val harness = Harness(
            state(chat = Chat(id = "c_secret", isGroup = false, chatType = "SECRET"), isSecretChat = false),
            dispatcher
        )

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatAsJson_marksNotPartialByDefault() {
        val harness = Harness(state(), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"partial\":false"))
    }

    @Test
    fun clearExportInfo_clearsExportInfoMessage() {
        val harness = Harness(ChatDetailUiState(exportInfoMessage = "done"), dispatcher)

        harness.controller().clearExportInfo()

        assertNull(harness.uiState.value.exportInfoMessage)
    }

    @Test
    fun exportChatAsJson_includesPerMessageFields() {
        val harness = Harness(
            state(
                messages = listOf(
                    message("m1", content = "hello", timestamp = 12345L, status = MessageStatus.READ),
                    message("m2", senderId = "other", content = "pic", type = MessageType.IMAGE, timestamp = 12346L),
                )
            ),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"sender\":\"user_me\""))
        assertTrue(json.contains("\"type\":\"IMAGE\""))
        assertTrue(json.contains("\"status\":\"READ\""))
        assertTrue(json.contains("\"timestamp\":12345"))
        assertTrue(json.contains("\"id\":\"m2\""))
    }

    @Test
    fun exportChatAsJson_returnsEmptyWhenOwnerIsFallbackMe() {
        val harness = Harness(state(), dispatcher).apply { ownerId = "me" }

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatAsJson_countsAllLoadedMessages() {
        val harness = Harness(
            state(messages = listOf(message("a"), message("b", content = "two"), message("c", content = "three"))),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"messageCount\":3"))
        assertTrue(json.contains("one") && json.contains("two") && json.contains("three"))
    }

    @Test
    fun exportChatAsJson_includesExportTimestamp() {
        val harness = Harness(state(), dispatcher)

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"exportedAt\":"))
        val raw = json.substringAfter("\"exportedAt\":").substringBefore(",").substringBefore("}")
        assertTrue((raw.trim().toLongOrNull() ?: 0L) > 0L)
    }

    @Test
    fun `exportChatAsJson exports a positive numeric exportedAt`() {
        val harness = Harness(state(), dispatcher)

        val json = harness.controller().exportChatAsJson()
        val raw = json.substringAfter("\"exportedAt\":").substringBefore(",").substringBefore("}")
        assertTrue((raw.trim().toLongOrNull() ?: 0L) > 0L)
    }

    @Test
    fun exportChatAsJson_marksDirectChatNotGroup() {
        val harness = Harness(state(), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"isGroup\":false"))
    }

    @Test
    fun `exportChatAsJson reports zero count for empty messages`() {
        val harness = Harness(state(), dispatcher)

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"messageCount\":0"))
        assertTrue(json.contains("\"partial\":false"))
    }

    @Test
    fun `exportChatAsJson includes blank group name verbatim`() {
        val harness = Harness(state(chat = Chat(id = "g1", isGroup = true, groupName = "")), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"groupName\":\"\""))
    }

    @Test
    fun `exportChatAsJson preserves message order`() {
        val harness = Harness(
            state(messages = listOf(message("m1"), message("m2", content = "two"), message("m3", content = "three"))),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()
        val first = json.indexOf("\"id\":\"m1\"")
        val second = json.indexOf("\"id\":\"m2\"")
        val third = json.indexOf("\"id\":\"m3\"")
        assertTrue(first >= 0 && first < second && second < third)
    }

    @Test
    fun `exportChatAsJson includes plain text content verbatim`() {
        val harness = Harness(state(messages = listOf(message("m1", content = "order 12345 confirmed"))), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("order 12345 confirmed"))
    }

    @Test
    fun `clearExportInfo leaves other info message untouched`() {
        val harness = Harness(ChatDetailUiState(exportInfoMessage = "done", infoMessage = "kept"), dispatcher)

        harness.controller().clearExportInfo()

        assertNull(harness.uiState.value.exportInfoMessage)
        assertEquals("kept", harness.uiState.value.infoMessage)
    }

    @Test
    fun exportChatAsJson_blocksSecretChatByStateFlagAlone() {
        val harness = Harness(state(chat = Chat(id = "c_flag", isGroup = false), isSecretChat = true), dispatcher)

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatAsJson_reportsEmptyWhenUserIdWhitespace() {
        val harness = Harness(state(), dispatcher).apply { ownerId = "   " }

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun `exportChatAsJson includes spaces group name verbatim`() {
        val harness = Harness(state(chat = Chat(id = "g1", isGroup = true, groupName = "   ")), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"groupName\":\"   \""))
    }

    @Test
    fun `exportChatAsJson includes empty content verbatim`() {
        val harness = Harness(state(messages = listOf(message("m1", content = ""))), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"content\":\"\""))
    }

    @Test
    fun `exportChatAsJson includes zero timestamp`() {
        val harness = Harness(state(messages = listOf(message("m1", content = "hi", timestamp = 0L))), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"timestamp\":0"))
    }

    @Test
    fun `exportChatAsJson counts messages from other chats without filtering`() {
        val harness = Harness(
            state(
                messages = listOf(
                    Message(id = "m1", chatId = "c1", senderId = "user_me", content = "one", type = MessageType.TEXT, timestamp = 0L),
                    Message(id = "m2", chatId = "c-other", senderId = "user_me", content = "two", type = MessageType.TEXT, timestamp = 0L),
                )
            ),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"messageCount\":2"))
        assertTrue(json.contains("one") && json.contains("two"))
    }

    @Test
    fun `exportChatAsJson reports empty when token is whitespace`() {
        val harness = Harness(state(), dispatcher).apply { token = "   " }

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun `exportChatAsJson marks partial with loaded messages`() {
        val harness = Harness(
            state(messages = listOf(message("m1"), message("m2", content = "two")), hasMoreOlderMessages = true),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"partial\":true"))
        assertTrue(json.contains("\"messageCount\":2"))
    }

    @Test
    fun `exportChatAsJson keeps list order when timestamps run backwards`() {
        val harness = Harness(
            state(
                messages = listOf(
                    message("m1", content = "first", timestamp = 300L),
                    message("m2", content = "second", timestamp = 100L),
                )
            ),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()
        val first = json.indexOf("\"id\":\"m1\"")
        val second = json.indexOf("\"id\":\"m2\"")
        assertTrue(first >= 0 && first < second)
    }

    @Test
    fun `exportChatAsJson twice returns full json both times`() {
        val harness = Harness(state(messages = listOf(message("m1"))), dispatcher)
        val controller = harness.controller()

        val first = controller.exportChatAsJson()
        val second = controller.exportChatAsJson()

        assertTrue(first.contains("\"chatId\":\"c1\"") && first.contains("\"messageCount\":1"))
        assertTrue(second.contains("\"chatId\":\"c1\"") && second.contains("\"messageCount\":1"))
    }

    @Test
    fun `exportChatAsJson reports null group name for direct chat`() {
        val harness = Harness(state(), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"groupName\":null"))
    }

    @Test
    fun `exportChatAsJson escapes quotes backslash and newline in content`() {
        val harness = Harness(
            state(messages = listOf(message("m1", content = "say \"hi\" \\ path\nline"))),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()
        assertTrue(json.contains("say \\\"hi\\\" \\\\ path\\nline"))
    }

    @Test
    fun `exportChatAsJson uses default sent status when message omits status`() {
        val harness = Harness(state(messages = listOf(message("m1"))), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"status\":\"SENT\""))
    }

    @Test
    fun `exportChatAsJson keeps negative timestamp verbatim`() {
        val harness = Harness(state(messages = listOf(message("m1", timestamp = -1L))), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"timestamp\":-1"))
    }

    @Test
    fun `exportChatAsJson reports zero count for empty group chat`() {
        val harness = Harness(state(chat = Chat(id = "g1", isGroup = true, groupName = "G")), dispatcher)

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"messageCount\":0"))
        assertTrue(json.contains("\"isGroup\":true"))
        assertTrue(json.contains("\"partial\":false"))
    }

    @Test
    fun `exportChatAsJson includes unicode content verbatim`() {
        val harness = Harness(state(messages = listOf(message("m1", content = "你好世界 🌍"))), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("你好世界 🌍"))
    }

    @Test
    fun `exportChatAsJson includes video failed message fields`() {
        val harness = Harness(
            state(
                messages = listOf(
                    message("m1", content = "clip", type = MessageType.VIDEO, timestamp = 777L, status = MessageStatus.FAILED),
                )
            ),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"type\":\"VIDEO\""))
        assertTrue(json.contains("\"status\":\"FAILED\""))
        assertTrue(json.contains("\"timestamp\":777"))
    }

    @Test
    fun `clearExportInfo keeps null export info null`() {
        val harness = Harness(ChatDetailUiState(exportInfoMessage = null, infoMessage = "kept"), dispatcher)

        harness.controller().clearExportInfo()

        assertNull(harness.uiState.value.exportInfoMessage)
        assertEquals("kept", harness.uiState.value.infoMessage)
    }

    @Test
    fun `exportChatAsJson escapes tab and carriage return in content`() {
        val harness = Harness(state(messages = listOf(message("m1", content = "a\tb\rc"))), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("a\\tb\\rc"))
    }

    @Test
    fun `exportChatAsJson includes id sender and type for each message`() {
        val harness = Harness(
            state(
                messages = listOf(
                    message("m-a", content = "one"),
                    message("m-b", senderId = "other", content = "pic", type = MessageType.IMAGE),
                )
            ),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"id\":\"m-a\""))
        assertTrue(json.contains("\"sender\":\"user_me\""))
        assertTrue(json.contains("\"type\":\"TEXT\""))
        assertTrue(json.contains("\"id\":\"m-b\""))
        assertTrue(json.contains("\"sender\":\"other\""))
        assertTrue(json.contains("\"type\":\"IMAGE\""))
    }

    @Test
    fun `exportChatAsJson includes failed status verbatim`() {
        val harness = Harness(
            state(messages = listOf(message("m1", content = "oops", status = MessageStatus.FAILED))),
            dispatcher
        )

        assertTrue(harness.controller().exportChatAsJson().contains("\"status\":\"FAILED\""))
    }

    @Test
    fun `exportChatAsJson keeps max timestamp verbatim`() {
        val harness = Harness(state(messages = listOf(message("m1", timestamp = Long.MAX_VALUE))), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("\"timestamp\":9223372036854775807"))
    }

    @Test
    fun `exportChatAsJson includes group id with messages and count`() {
        val harness = Harness(
            state(
                chat = Chat(id = "g9", isGroup = true, groupName = "Team"),
                messages = listOf(message("m1"), message("m2", senderId = "other", content = "two")),
            ),
            dispatcher
        )

        val json = harness.controller().exportChatAsJson()

        assertTrue(json.contains("\"chatId\":\"g9\""))
        assertTrue(json.contains("\"isGroup\":true"))
        assertTrue(json.contains("\"groupName\":\"Team\""))
        assertTrue(json.contains("\"messageCount\":2"))
    }

    @Test
    fun `exportChatAsJson includes punctuation content verbatim`() {
        val harness = Harness(state(messages = listOf(message("m1", content = "a+b=c & d<e>"))), dispatcher)

        assertTrue(harness.controller().exportChatAsJson().contains("a+b=c & d<e>"))
    }

    @Test
    fun exportChatHistory_blocksSecretChat() = runTest(dispatcher) {
        val secretChat = Chat(id = "c_secret", isGroup = false, chatType = "SECRET")
        val harness = Harness(state(chat = secretChat, isSecretChat = true), dispatcher)

        harness.controller().exportChatHistory()
        harness.settle()

        assertTrue(harness.uiState.value.exportInfoMessage.orEmpty().contains("text_"))
        assertTrue(harness.recentCalls.isEmpty())
    }

    @Test
    fun exportChatHistory_blocksWhenSecretCapsOverride() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            secretCaps = ConversationPrivacyCapabilities(isSecretChat = true, isLocked = false)
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_SECRET_CHAT_EXPORT_BLOCKED", harness.uiState.value.exportInfoMessage)
        assertTrue(harness.recentCalls.isEmpty())
    }

    @Test
    fun exportChatHistory_blocksPinLockedChatBeforeReadingMessages() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            secretCaps = ConversationPrivacyCapabilities(isSecretChat = false, isLocked = true)
            recentMessages = listOf(message("m1"))
            writtenFile = File.createTempFile("export", ".txt")
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_SECRET_CHAT_EXPORT_BLOCKED", harness.uiState.value.exportInfoMessage)
        assertTrue(harness.recentCalls.isEmpty())
        assertEquals(0, harness.writeCalls)
        assertTrue(harness.sharedFiles.isEmpty())
    }

    @Test
    fun exportChatHistory_blocksNormalChatWhenCapabilitiesUnavailable() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            secretCaps = null
            recentMessages = listOf(message("m1"))
            writtenFile = File.createTempFile("export", ".txt")
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_SECRET_CHAT_EXPORT_BLOCKED", harness.uiState.value.exportInfoMessage)
        assertTrue(harness.recentCalls.isEmpty())
        assertEquals(0, harness.writeCalls)
        assertTrue(harness.sharedFiles.isEmpty())
    }

    @Test
    fun exportChatHistory_blocksSecretChatWhenCapabilitiesUnavailable() = runTest(dispatcher) {
        val harness = Harness(
            state(chat = Chat(id = "c_secret", isGroup = false, chatType = "SECRET"), isSecretChat = true),
            dispatcher
        ).apply {
            secretCaps = null
            recentMessages = listOf(message("m_sec", content = "Secret content"))
            writtenFile = File.createTempFile("export", ".txt")
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_SECRET_CHAT_EXPORT_BLOCKED", harness.uiState.value.exportInfoMessage)
        assertTrue(harness.recentCalls.isEmpty())
        assertEquals(0, harness.writeCalls)
        assertTrue(harness.sharedFiles.isEmpty())
    }

    @Test
    fun secretChatWithNullCapabilitiesBlocksHistoryFileAndJson() = runTest(dispatcher) {
        val secretChat = Chat(id = "c_secret", isGroup = false, chatType = "SECRET")
        val harness = Harness(
            state(chat = secretChat, messages = listOf(message("m_sec", content = "Secret content")), isSecretChat = true),
            dispatcher
        ).apply {
            secretCaps = null
            recentMessages = listOf(message("m_sec", content = "Secret content"))
            writtenFile = File.createTempFile("export", ".txt")
        }

        assertEquals("{}", harness.controller().exportChatAsJson())
        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals(0, harness.writeCalls)
        assertTrue(harness.recentCalls.isEmpty())
        assertTrue(harness.sharedFiles.isEmpty())
    }

    @Test
    fun exportChatAsJson_returnsEmptyWhenCapabilitiesUnavailable() {
        val harness = Harness(
            state(messages = listOf(message("m1", content = "should not leak"))),
            dispatcher
        ).apply { secretCaps = null }

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatAsJson_returnsEmptyForPinLockedChat() {
        val harness = Harness(
            state(messages = listOf(message("m1", content = "should not leak"))),
            dispatcher
        ).apply { secretCaps = ConversationPrivacyCapabilities(isSecretChat = false, isLocked = true) }

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatHistory_reportsDisabledAndTouchesNoRepoWhenFlagHardOff() = runTest(dispatcher) {
        val harness = Harness(state(chat = null), dispatcher).apply { exportEnabled = false }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_EXPORT_DISABLED", harness.uiState.value.exportInfoMessage)
        assertTrue(harness.recentCalls.isEmpty())
    }

    @Test
    fun exportChatHistory_reportsSessionExpiredWhenTokenBlank() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply { token = null }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_SESSION_EXPIRED", harness.uiState.value.exportInfoMessage)
        assertEquals(1, harness.sessionGateCalls)
        assertTrue(harness.recentCalls.isEmpty())
    }

    @Test
    fun exportChatHistory_reportsEmptyWhenRepoEmpty() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher)

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_EXPORT_EMPTY", harness.uiState.value.exportInfoMessage)
        assertEquals(listOf("c1" to 2000), harness.recentCalls)
        assertEquals(0, harness.writeCalls)
    }

    @Test
    fun exportChatHistory_reportsFailedWhenRepoThrows() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply { recentThrows = RuntimeException("boom") }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_EXPORT_FAILED", harness.uiState.value.exportInfoMessage)
        assertEquals(0, harness.writeCalls)
        assertTrue(harness.sharedFiles.isEmpty())
    }

    @Test
    fun exportChatHistory_reportsSessionExpiredBeforeReadingWhenGateRejects() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            sessionAllowed = false
            recentMessages = listOf(message("m1"))
            writtenFile = File.createTempFile("export", ".txt")
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_SESSION_EXPIRED", harness.uiState.value.exportInfoMessage)
        assertTrue(harness.recentCalls.isEmpty())
        assertEquals(0, harness.writeCalls)
        assertTrue(harness.sharedFiles.isEmpty())
    }

    @Test
    fun exportChatHistory_reportsSessionExpiredWhenOwnerMissing() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            ownerId = null
            recentMessages = listOf(message("m1"))
            writtenFile = File.createTempFile("export", ".txt")
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_SESSION_EXPIRED", harness.uiState.value.exportInfoMessage)
        assertTrue(harness.recentCalls.isEmpty())
        assertEquals(0, harness.writeCalls)
    }

    @Test
    fun exportChatHistory_reportsSessionExpiredBeforeWriteWhenSessionRevoked() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            sessionResponses += listOf(true, false)
            recentMessages = listOf(message("m1"))
            writtenFile = File.createTempFile("export", ".txt")
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_SESSION_EXPIRED", harness.uiState.value.exportInfoMessage)
        assertEquals(2, harness.sessionGateCalls)
        assertEquals(listOf("c1" to 2000), harness.recentCalls)
        assertEquals(0, harness.writeCalls)
        assertTrue(harness.sharedFiles.isEmpty())
    }

    @Test
    fun exportChatHistory_reportsSessionExpiredBeforeShareWhenSessionRevoked() = runTest(dispatcher) {
        val file = File.createTempFile("export", ".txt")
        val harness = Harness(state(), dispatcher).apply {
            sessionResponses += listOf(true, true, false)
            recentMessages = listOf(message("m1"))
            writtenFile = file
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_SESSION_EXPIRED", harness.uiState.value.exportInfoMessage)
        assertEquals(3, harness.sessionGateCalls)
        assertEquals(1, harness.writeCalls)
        assertTrue(harness.sharedFiles.isEmpty())
    }

    @Test
    fun exportChatHistory_writesOutcomeToExportInfoMessage() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            recentMessages = listOf(message("m1"))
            writtenFile = File.createTempFile("export", ".txt")
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_EXPORT_DONE", harness.uiState.value.exportInfoMessage)
        assertNull(harness.uiState.value.infoMessage)
    }

    @Test
    fun exportChatHistory_writesAndSharesOnSuccess() = runTest(dispatcher) {
        val file = File.createTempFile("export", ".txt")
        val harness = Harness(state(), dispatcher).apply {
            recentMessages = listOf(
                message("m1", senderId = "u2", content = "hi"),
                message("m2", content = "hello"),
            )
            writtenFile = file
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_EXPORT_DONE", harness.uiState.value.exportInfoMessage)
        assertEquals(3, harness.sessionGateCalls)
        assertEquals(listOf("c1" to 2000), harness.recentCalls)
        assertEquals(1, harness.writeCalls)
        assertEquals("U2", harness.writtenChatName)
        assertEquals("user_me", harness.writtenOwnerId)
        assertEquals(listOf("m2", "m1"), harness.writtenMessages.map { it.id })
        assertEquals(listOf("Me", "U2"), harness.writtenSenderNames)
        assertEquals(listOf(file), harness.sharedFiles)
    }

    @Test
    fun exportChatHistory_reportsFailedWhenWriteReturnsNull() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            recentMessages = listOf(message("m1"))
            writtenFile = null
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_EXPORT_FAILED", harness.uiState.value.exportInfoMessage)
        assertEquals(1, harness.writeCalls)
        assertTrue(harness.sharedFiles.isEmpty())
    }

    @Test
    fun exportChatHistory_reportsFailedWhenShareFails() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            recentMessages = listOf(message("m1"))
            writtenFile = File.createTempFile("export", ".txt")
            shareResult = false
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_EXPORT_FAILED", harness.uiState.value.exportInfoMessage)
        assertEquals(1, harness.sharedFiles.size)
    }

    @Test
    fun exportChatHistory_usesGroupNameFallbackWhenBlank() = runTest(dispatcher) {
        val harness = Harness(state(chat = Chat(id = "g1", isGroup = true, groupName = null)), dispatcher).apply {
            recentMessages = listOf(message("m1"))
            writtenFile = File.createTempFile("export", ".txt")
        }

        harness.controller().exportChatHistory()
        harness.settle()

        assertEquals("text_GROUP_NAME", harness.writtenChatName)
        assertEquals("text_EXPORT_DONE", harness.uiState.value.exportInfoMessage)
    }

    @Test
    fun exportChatHistory_skipsWhenChatMissing() = runTest(dispatcher) {
        val harness = Harness(state(chat = null), dispatcher)

        harness.controller().exportChatHistory()
        harness.settle()

        assertNull(harness.uiState.value.exportInfoMessage)
        assertTrue(harness.recentCalls.isEmpty())
    }

    @Test
    fun exportChatAsJson_blocksWhenSessionGateRejects() {
        val harness = Harness(state(), dispatcher).apply { sessionAllowed = false }

        assertEquals("{}", harness.controller().exportChatAsJson())
    }

    @Test
    fun exportChatToSink_writesSafeJsonAndResetsProgress() = runTest(dispatcher) {
        val harness = Harness(state(), dispatcher).apply {
            recentMessages = listOf(
                message("m2", senderId = "user_me", content = "second", timestamp = 200L),
                message("m1", senderId = "u2", content = "first", timestamp = 100L),
                message("m-sys", senderId = "sys", content = "skip", type = MessageType.SYSTEM, timestamp = 150L),
            )
        }
        val writer = StringWriter()
        var deleteCalls = 0

        val controller = harness.controller()
        controller.exportChatToSink(
            format = ChatExportFormat.JSON,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            exportedAtMs = 1_700_000_000_000L,
            openWriter = { writer },
            deleteAbandonedOutput = { deleteCalls += 1 },
        )
        harness.settle()

        assertEquals(0, deleteCalls)
        assertEquals(ChatExportProgress.Idle, controller.exportProgress.value)
        assertEquals("text_EXPORT_DONE_COUNT", harness.uiState.value.exportInfoMessage)
        assertEquals(listOf("c1" to 201), harness.recentCalls)
        val parsed = JSONObject(writer.toString())
        assertEquals(2, parsed.getInt("messageCount"))
        assertEquals(1, parsed.getInt("skippedCount"))
        assertFalse(parsed.getBoolean("partial"))
        assertEquals("m1", parsed.getJSONArray("messages").getJSONObject(0).getString("id"))
        assertEquals("m2", parsed.getJSONArray("messages").getJSONObject(1).getString("id"))
    }

    @Test
    fun exportChatToSink_marksPartialWhenMoreLocalMessagesExist() = runTest(dispatcher) {
        val many = (201 downTo 1).map { index ->
            message("m$index", timestamp = index.toLong())
        }
        val harness = Harness(state(), dispatcher).apply { recentMessages = many }
        val writer = StringWriter()

        harness.controller().exportChatToSink(
            format = ChatExportFormat.JSON,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            exportedAtMs = 1_700_000_000_000L,
            openWriter = { writer },
        )
        harness.settle()

        val parsed = JSONObject(writer.toString())
        assertTrue(parsed.getBoolean("partial"))
        assertEquals(200, parsed.getInt("messageCount"))
        assertEquals("m2", parsed.getJSONArray("messages").getJSONObject(0).getString("id"))
        assertEquals("m201", parsed.getJSONArray("messages").getJSONObject(199).getString("id"))
    }

    @Test
    fun exportChatToSink_deletesAbandonedOutputForDisabledMismatchSecretAndEmpty() = runTest(dispatcher) {
        val disabled = Harness(state(), dispatcher).apply { exportEnabled = false }
        var disabledDeleted = 0
        disabled.controller().exportChatToSink(
            format = ChatExportFormat.TEXT,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            openWriter = { error("must not open") },
            deleteAbandonedOutput = { disabledDeleted += 1 },
        )
        disabled.settle()
        assertEquals(1, disabledDeleted)
        assertEquals("text_EXPORT_DISABLED", disabled.uiState.value.exportInfoMessage)

        val wrongAccount = Harness(state(), dispatcher).apply { ownerId = "other_user" }
        var mismatchDeleted = 0
        wrongAccount.controller().exportChatToSink(
            format = ChatExportFormat.JSON,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            openWriter = { error("must not open") },
            deleteAbandonedOutput = { mismatchDeleted += 1 },
        )
        wrongAccount.settle()
        assertEquals(1, mismatchDeleted)
        assertEquals("text_SESSION_EXPIRED", wrongAccount.uiState.value.exportInfoMessage)
        assertTrue(wrongAccount.recentCalls.isEmpty())

        val secret = Harness(state(isSecretChat = true), dispatcher)
        var secretDeleted = 0
        secret.controller().exportChatToSink(
            format = ChatExportFormat.JSON,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            openWriter = { error("must not open") },
            deleteAbandonedOutput = { secretDeleted += 1 },
        )
        secret.settle()
        assertEquals(1, secretDeleted)
        assertEquals("text_SECRET_CHAT_EXPORT_BLOCKED", secret.uiState.value.exportInfoMessage)

        val onlySkipped = Harness(state(), dispatcher).apply {
            recentMessages = listOf(message("s", type = MessageType.SK_DIST, content = "key"))
        }
        var emptyDeleted = 0
        onlySkipped.controller().exportChatToSink(
            format = ChatExportFormat.JSON,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            openWriter = { error("must not open") },
            deleteAbandonedOutput = { emptyDeleted += 1 },
        )
        onlySkipped.settle()
        assertEquals(1, emptyDeleted)
        assertEquals("text_EXPORT_EMPTY", onlySkipped.uiState.value.exportInfoMessage)
    }

    @Test
    fun exportChatToSink_rechecksCapabilitiesAndSessionAfterLoadAndWrite() = runTest(dispatcher) {
        val lockedAfterLoad = Harness(state(), dispatcher).apply {
            recentMessages = listOf(message("m1", content = "secret"))
        }
        var capCalls = 0
        var deletedAfterCap = 0
        val capController = ChatExportController(
            getRecentMessages = { _, _ -> lockedAfterLoad.recentMessages },
            uiState = lockedAfterLoad.uiState,
            textProvider = { key, _ -> "text_$key" },
            scope = lockedAfterLoad.scope,
            ioDispatcher = dispatcher,
            exportEnabled = { true },
            currentUserId = { "user_me" },
            sessionToken = { "valid" },
            sessionMayContinue = { true },
            secretChatCapabilities = {
                capCalls += 1
                if (capCalls == 1) {
                    ConversationPrivacyCapabilities(isSecretChat = false, isLocked = false)
                } else {
                    ConversationPrivacyCapabilities(isSecretChat = true, isLocked = false)
                }
            },
            maxMessages = 2000,
            formatVersion = 1,
            writeExportFile = { _, _, _, _, _, _ -> null },
            shareExportFile = { _, _ -> false },
        )
        capController.exportChatToSink(
            format = ChatExportFormat.JSON,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            openWriter = { error("must not open after capability flipped") },
            deleteAbandonedOutput = { deletedAfterCap += 1 },
        )
        lockedAfterLoad.settle()
        assertEquals(1, deletedAfterCap)
        assertEquals("text_SECRET_CHAT_EXPORT_BLOCKED", lockedAfterLoad.uiState.value.exportInfoMessage)

        val sessionLostAfterWrite = Harness(state(), dispatcher).apply {
            recentMessages = listOf(message("m1", content = "hi"))
            sessionResponses += listOf(true, true, true, false)
        }
        var deletedAfterWrite = 0
        sessionLostAfterWrite.controller().exportChatToSink(
            format = ChatExportFormat.TEXT,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            openWriter = { StringWriter() },
            deleteAbandonedOutput = { deletedAfterWrite += 1 },
        )
        sessionLostAfterWrite.settle()
        assertEquals(1, deletedAfterWrite)
        assertEquals("text_SESSION_EXPIRED", sessionLostAfterWrite.uiState.value.exportInfoMessage)
    }

    @Test
    fun exportChatToSink_cleansUpOnWriteFailureAndCancel() = runTest(dispatcher) {
        val nullWriterHarness = Harness(state(), dispatcher).apply {
            recentMessages = listOf(message("m1", content = "hi"))
        }
        var nullDeleted = 0
        nullWriterHarness.controller().exportChatToSink(
            format = ChatExportFormat.JSON,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            openWriter = { null },
            deleteAbandonedOutput = { nullDeleted += 1 },
        )
        nullWriterHarness.settle()
        assertEquals(1, nullDeleted)
        assertEquals("text_EXPORT_FAILED", nullWriterHarness.uiState.value.exportInfoMessage)

        val ioHarness = Harness(state(), dispatcher).apply {
            recentMessages = listOf(message("m1", content = "hi"))
        }
        var ioDeleted = 0
        ioHarness.controller().exportChatToSink(
            format = ChatExportFormat.TEXT,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            openWriter = {
                object : Writer() {
                    override fun write(cbuf: CharArray, off: Int, len: Int) {
                        throw IOException("boom")
                    }

                    override fun flush() = Unit
                    override fun close() = Unit
                }
            },
            deleteAbandonedOutput = { ioDeleted += 1 },
        )
        ioHarness.settle()
        assertEquals(1, ioDeleted)
        assertEquals("text_EXPORT_FAILED", ioHarness.uiState.value.exportInfoMessage)

        val cancelHarness = Harness(state(), dispatcher).apply {
            recentMessages = (1..20).map { index -> message("m$index", content = "line-$index") }
        }
        var cancelDeleted = 0
        val controller = cancelHarness.controller()
        val cancellingWriter = object : Writer() {
            private var writes = 0
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                writes += 1
                if (writes == 5) controller.cancelExport(userInitiated = true)
            }

            override fun flush() = Unit
            override fun close() = Unit
        }
        controller.exportChatToSink(
            format = ChatExportFormat.JSON,
            scopeLimit = ChatExportScope.RECENT_200,
            expectedChatId = "c1",
            expectedOwnerId = "user_me",
            openWriter = { cancellingWriter },
            deleteAbandonedOutput = { cancelDeleted += 1 },
        )
        cancelHarness.settle()
        assertEquals(1, cancelDeleted)
        assertEquals(ChatExportProgress.Idle, controller.exportProgress.value)
        assertEquals("text_EXPORT_CANCELLED", cancelHarness.uiState.value.exportInfoMessage)
    }
}
