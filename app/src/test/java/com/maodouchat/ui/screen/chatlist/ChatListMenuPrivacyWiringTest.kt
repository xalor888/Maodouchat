package com.maodouchat.ui.screen.chatlist

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChatListMenuPrivacyWiringTest {

    private val dialogs =
        File("src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScreenDialogs.kt").readText()
    private val row =
        File("src/main/java/com/maodouchat/ui/screen/chatlist/ChatListSwipeRow.kt").readText()

    @Test
    fun `secret and locked chat menu entries are guarded by ChatListMenuPolicy`() {
        assertTrue(dialogs.contains("ChatListMenuPolicy.visibility("))
        assertTrue(dialogs.contains("if (menuVisibility.canCopyName)"))
        assertTrue(dialogs.contains("if (menuVisibility.canViewProfile)"))
        assertTrue(dialogs.contains("if (menuVisibility.canClearHistory)"))
    }

    @Test
    fun `clear local history goes through sensitive action gate`() {
        assertTrue(dialogs.contains("ChatListClearHistoryGate("))
        assertTrue(dialogs.contains("clearHistoryGate.request("))
        assertTrue(dialogs.contains("SensitiveActionGate.confirm("))
        assertTrue(dialogs.contains("SensitiveAction.CLEAR_CHAT_HISTORY"))
        assertTrue(dialogs.contains("if (!canClearHistory)"))
        assertFalse(
            "清空历史不得在确认按钮里绕过门禁直接调用 ViewModel",
            dialogs.contains("viewModel.clearLocalChatHistory(chat.id)"),
        )
    }

    @Test
    fun `identity changed marker uses peer policy not first participant`() {
        assertTrue(row.contains("ChatListIdentityChangePolicy.isPeerIdentityChanged("))
        assertFalse(
            "identityChanged 不得再用 participants.firstOrNull() 取参与者",
            row.contains("participants.firstOrNull()?.id in state.identityChangedUserIds"),
        )
    }
}
