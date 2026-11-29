// Fuzz / random-oracle tests for chatExportTextResId (checklist line 931,
// 234th block). Test-only, zero production changes. Oracle is the hand-written
// enum -> R.string table read from the production file; the pinned test nails
// all 8 entries so a swapped resource shows up even if the random draw misses it.
package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import com.maodouchat.domain.messaging.ChatExportText
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun exportResIdOracle234c(key: ChatExportText): Int = when (key) {
    ChatExportText.EXPORT_DISABLED -> R.string.chat_export_disabled
    ChatExportText.SECRET_CHAT_EXPORT_BLOCKED -> R.string.secret_chat_export_blocked
    ChatExportText.SESSION_EXPIRED -> R.string.error_session_expired
    ChatExportText.EXPORT_EMPTY -> R.string.chat_export_empty
    ChatExportText.GROUP_NAME -> R.string.chat_group
    ChatExportText.EXPORT_SHARE_TITLE -> R.string.chat_export_share_title
    ChatExportText.EXPORT_DONE -> R.string.chat_export_done
    ChatExportText.EXPORT_FAILED -> R.string.chat_export_failed
}

class ChatExportTextMappingFuzzTest {

    @Test
    fun randomResIdMatchesOracle() {
        val entries = ChatExportText.entries
        val r = Random(234103)
        repeat(300) {
            val key = entries[r.nextInt(entries.size)]
            assertEquals(exportResIdOracle234c(key), chatExportTextResId(key), key.name)
        }
    }

    @Test
    fun pinnedAllEntries() {
        assertEquals(8, ChatExportText.entries.size)
        assertEquals(R.string.chat_export_disabled, chatExportTextResId(ChatExportText.EXPORT_DISABLED))
        assertEquals(R.string.secret_chat_export_blocked, chatExportTextResId(ChatExportText.SECRET_CHAT_EXPORT_BLOCKED))
        assertEquals(R.string.error_session_expired, chatExportTextResId(ChatExportText.SESSION_EXPIRED))
        assertEquals(R.string.chat_export_empty, chatExportTextResId(ChatExportText.EXPORT_EMPTY))
        assertEquals(R.string.chat_group, chatExportTextResId(ChatExportText.GROUP_NAME))
        assertEquals(R.string.chat_export_share_title, chatExportTextResId(ChatExportText.EXPORT_SHARE_TITLE))
        assertEquals(R.string.chat_export_done, chatExportTextResId(ChatExportText.EXPORT_DONE))
        assertEquals(R.string.chat_export_failed, chatExportTextResId(ChatExportText.EXPORT_FAILED))
    }

    @Test
    fun distinctResIds() {
        val ids = ChatExportText.entries.map { chatExportTextResId(it) }
        assertEquals(8, ids.toSet().size)
    }

    @Test
    fun nonZeroResIds() {
        assertTrue(ChatExportText.entries.all { chatExportTextResId(it) != 0 })
    }
}
