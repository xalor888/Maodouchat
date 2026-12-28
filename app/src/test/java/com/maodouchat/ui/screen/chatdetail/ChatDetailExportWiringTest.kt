package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.domain.messaging.ChatExportText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDetailExportWiringTest {

    private val chatDetailDir: File
        get() = listOf(
            File("src/main/java/com/maodouchat/ui/screen/chatdetail"),
            File("app/src/main/java/com/maodouchat/ui/screen/chatdetail"),
        ).first { it.isDirectory }

    @Test
    fun `canShowChatExportMenuItem hides export for disabled secret locked or missing chats`() {
        val normalChat = Chat(id = "c1")
        val secretChat = Chat(id = "s1", chatType = "SECRET")

        assertTrue(canShowChatExportMenuItem(true, ChatDetailUiState(chat = normalChat)))
        assertTrue(
            canShowChatExportMenuItem(
                true,
                ChatDetailUiState(chat = normalChat, isChatLocked = true, isChatUnlocked = true),
            ),
        )
        assertFalse(canShowChatExportMenuItem(false, ChatDetailUiState(chat = normalChat)))
        assertFalse(canShowChatExportMenuItem(true, ChatDetailUiState(chat = null)))
        assertFalse(canShowChatExportMenuItem(true, ChatDetailUiState(chat = secretChat)))
        assertFalse(canShowChatExportMenuItem(true, ChatDetailUiState(chat = normalChat, isSecretChat = true)))
        assertFalse(
            canShowChatExportMenuItem(
                true,
                ChatDetailUiState(chat = normalChat, isChatLocked = true, isChatUnlocked = false),
            ),
        )
    }

    @Test
    fun `chat detail export entry wires flag step-up auth SAF and teardown cancellation`() {
        val topBar = File(chatDetailDir, "ChatDetailTopBar.kt").readText()
        val exportHost = File(chatDetailDir, "ChatDetailExportDialog.kt").readText()
        val viewModel = File(chatDetailDir, "ChatDetailViewModel.kt").readText()
        val routeEntry = File(chatDetailDir, "ChatDetailRouteEntryDialogs.kt").readText()

        assertTrue(topBar.contains("canShowChatExportMenuItem("))
        assertTrue(topBar.contains("RuntimeFlags.CHAT_EXPORT"))
        assertTrue(topBar.contains("dialogs.showExportDialog = true"))
        assertTrue(routeEntry.contains("ChatDetailExportHost("))
        assertTrue(exportHost.contains("SensitiveActionGate.confirm("))
        assertTrue(exportHost.contains("SensitiveAction.EXPORT_CHAT"))
        assertTrue(exportHost.contains("ActivityResultContracts.CreateDocument(ChatExportFormat.JSON.mimeType)"))
        assertTrue(exportHost.contains("ActivityResultContracts.CreateDocument(ChatExportFormat.TEXT.mimeType)"))
        assertTrue(exportHost.contains("ChatExport.deleteSafDocument(context, uri)"))
        assertTrue(exportHost.contains("viewModel.cancelChatExport(userInitiated = true)"))
        assertTrue(viewModel.contains("chatExportController.cancelExport(userInitiated = false)"))
    }

    @Test
    fun `chatExportTextResId maps all export text keys cleanly`() {
        assertEquals(ChatExportText.entries.size, ChatExportText.entries.map(::chatExportTextResId).toSet().size)
    }
}
