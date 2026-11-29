// Fuzz / random-oracle tests for chatGroupRevisionTextResId (checklist line 931,
// 232nd block). Test-only, zero production changes. Oracle is the hand-written
// enum -> R.string table read from the production file; the pinned test nails
// all 9 entries so a swapped resource shows up even if the random draw misses it.
package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import com.maodouchat.domain.messaging.ChatGroupRevisionText
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun revisionResIdOracle232(key: ChatGroupRevisionText): Int = when (key) {
    ChatGroupRevisionText.LEFT_GROUP_KEY_CLEARED -> R.string.chat_left_group_key_cleared
    ChatGroupRevisionText.GROUP_MEMBERS_CHANGED_KEY -> R.string.chat_group_members_changed_key
    ChatGroupRevisionText.GROUP_NAME_UPDATED -> R.string.chat_group_name_updated
    ChatGroupRevisionText.GROUP_ROLE_UPDATED -> R.string.chat_group_role_updated
    ChatGroupRevisionText.GROUP_TITLE_UPDATED -> R.string.chat_group_title_updated
    ChatGroupRevisionText.GROUP_NICKNAME_UPDATED -> R.string.chat_group_nickname_updated
    ChatGroupRevisionText.GROUP_ANNOUNCEMENT_UPDATED -> R.string.chat_group_announcement_updated
    ChatGroupRevisionText.GROUP_MUTE_UPDATED -> R.string.chat_group_mute_updated
    ChatGroupRevisionText.GROUP_INFO_UPDATED -> R.string.chat_group_info_updated
}

class ChatGroupRevisionTextMappingFuzzTest {

    @Test
    fun randomResIdMatchesOracle() {
        val entries = ChatGroupRevisionText.entries
        val r = Random(232201)
        repeat(300) {
            val key = entries[r.nextInt(entries.size)]
            assertEquals(revisionResIdOracle232(key), chatGroupRevisionTextResId(key), key.name)
        }
    }

    @Test
    fun pinnedAllEntries() {
        assertEquals(9, ChatGroupRevisionText.entries.size)
        assertEquals(R.string.chat_left_group_key_cleared, chatGroupRevisionTextResId(ChatGroupRevisionText.LEFT_GROUP_KEY_CLEARED))
        assertEquals(R.string.chat_group_members_changed_key, chatGroupRevisionTextResId(ChatGroupRevisionText.GROUP_MEMBERS_CHANGED_KEY))
        assertEquals(R.string.chat_group_name_updated, chatGroupRevisionTextResId(ChatGroupRevisionText.GROUP_NAME_UPDATED))
        assertEquals(R.string.chat_group_role_updated, chatGroupRevisionTextResId(ChatGroupRevisionText.GROUP_ROLE_UPDATED))
        assertEquals(R.string.chat_group_title_updated, chatGroupRevisionTextResId(ChatGroupRevisionText.GROUP_TITLE_UPDATED))
        assertEquals(R.string.chat_group_nickname_updated, chatGroupRevisionTextResId(ChatGroupRevisionText.GROUP_NICKNAME_UPDATED))
        assertEquals(R.string.chat_group_announcement_updated, chatGroupRevisionTextResId(ChatGroupRevisionText.GROUP_ANNOUNCEMENT_UPDATED))
        assertEquals(R.string.chat_group_mute_updated, chatGroupRevisionTextResId(ChatGroupRevisionText.GROUP_MUTE_UPDATED))
        assertEquals(R.string.chat_group_info_updated, chatGroupRevisionTextResId(ChatGroupRevisionText.GROUP_INFO_UPDATED))
    }

    @Test
    fun distinctResIds() {
        val ids = ChatGroupRevisionText.entries.map { chatGroupRevisionTextResId(it) }
        assertEquals(9, ids.toSet().size)
    }

    @Test
    fun nonZeroResIds() {
        assertTrue(ChatGroupRevisionText.entries.all { chatGroupRevisionTextResId(it) != 0 })
    }
}
