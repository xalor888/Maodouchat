// Fuzz / random-oracle tests for groupMutationMessageResId (checklist line 931,
// 232nd block). Test-only, zero production changes. Oracle is the hand-written
// enum -> R.string table read from the production file; the pinned test nails
// all 18 entries so a swapped resource shows up even if the random draw misses it.
package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import com.maodouchat.domain.groups.GroupMutationMessage
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun mutationResIdOracle232(message: GroupMutationMessage): Int = when (message) {
    GroupMutationMessage.GROUP_NAME_UPDATED -> R.string.chat_group_name_updated
    GroupMutationMessage.ANNOUNCEMENT_CLEARED -> R.string.group_detail_announcement_cleared
    GroupMutationMessage.ANNOUNCEMENT_UPDATED -> R.string.chat_group_announcement_updated
    GroupMutationMessage.NICKNAME_UPDATED -> R.string.chat_group_nickname_updated
    GroupMutationMessage.MEMBER_ADDED -> R.string.chat_group_member_added_key
    GroupMutationMessage.MEMBER_REMOVED -> R.string.chat_group_member_removed_key
    GroupMutationMessage.ROLE_UPDATED -> R.string.chat_group_role_updated
    GroupMutationMessage.TRANSFER_SUCCESS -> R.string.group_detail_transfer_success
    GroupMutationMessage.TITLE_UPDATED -> R.string.chat_group_title_updated
    GroupMutationMessage.MUTE_SET -> R.string.group_detail_mute_set
    GroupMutationMessage.MUTE_CLEARED -> R.string.group_detail_mute_cleared
    GroupMutationMessage.MUTE_ALL_SET -> R.string.group_detail_mute_all_set
    GroupMutationMessage.MUTE_ALL_CLEARED -> R.string.group_detail_mute_all_cleared
    GroupMutationMessage.SESSION_EXPIRED -> R.string.error_session_expired
    GroupMutationMessage.OPERATION_FAILED -> R.string.group_detail_operation_failed
    GroupMutationMessage.IMAGE_PROCESS_FAILED -> R.string.settings_image_process_failed
    GroupMutationMessage.AVATAR_UPDATED -> R.string.group_detail_avatar_updated
    GroupMutationMessage.AVATAR_FAILED -> R.string.group_detail_avatar_failed
}

class GroupMutationMessageMappingFuzzTest {

    @Test
    fun randomResIdMatchesOracle() {
        val entries = GroupMutationMessage.entries
        val r = Random(232301)
        repeat(300) {
            val message = entries[r.nextInt(entries.size)]
            assertEquals(mutationResIdOracle232(message), groupMutationMessageResId(message), message.name)
        }
    }

    @Test
    fun pinnedAllEntries() {
        assertEquals(18, GroupMutationMessage.entries.size)
        assertEquals(R.string.chat_group_name_updated, groupMutationMessageResId(GroupMutationMessage.GROUP_NAME_UPDATED))
        assertEquals(R.string.group_detail_announcement_cleared, groupMutationMessageResId(GroupMutationMessage.ANNOUNCEMENT_CLEARED))
        assertEquals(R.string.chat_group_announcement_updated, groupMutationMessageResId(GroupMutationMessage.ANNOUNCEMENT_UPDATED))
        assertEquals(R.string.chat_group_nickname_updated, groupMutationMessageResId(GroupMutationMessage.NICKNAME_UPDATED))
        assertEquals(R.string.chat_group_member_added_key, groupMutationMessageResId(GroupMutationMessage.MEMBER_ADDED))
        assertEquals(R.string.chat_group_member_removed_key, groupMutationMessageResId(GroupMutationMessage.MEMBER_REMOVED))
        assertEquals(R.string.chat_group_role_updated, groupMutationMessageResId(GroupMutationMessage.ROLE_UPDATED))
        assertEquals(R.string.group_detail_transfer_success, groupMutationMessageResId(GroupMutationMessage.TRANSFER_SUCCESS))
        assertEquals(R.string.chat_group_title_updated, groupMutationMessageResId(GroupMutationMessage.TITLE_UPDATED))
        assertEquals(R.string.group_detail_mute_set, groupMutationMessageResId(GroupMutationMessage.MUTE_SET))
        assertEquals(R.string.group_detail_mute_cleared, groupMutationMessageResId(GroupMutationMessage.MUTE_CLEARED))
        assertEquals(R.string.group_detail_mute_all_set, groupMutationMessageResId(GroupMutationMessage.MUTE_ALL_SET))
        assertEquals(R.string.group_detail_mute_all_cleared, groupMutationMessageResId(GroupMutationMessage.MUTE_ALL_CLEARED))
        assertEquals(R.string.error_session_expired, groupMutationMessageResId(GroupMutationMessage.SESSION_EXPIRED))
        assertEquals(R.string.group_detail_operation_failed, groupMutationMessageResId(GroupMutationMessage.OPERATION_FAILED))
        assertEquals(R.string.settings_image_process_failed, groupMutationMessageResId(GroupMutationMessage.IMAGE_PROCESS_FAILED))
        assertEquals(R.string.group_detail_avatar_updated, groupMutationMessageResId(GroupMutationMessage.AVATAR_UPDATED))
        assertEquals(R.string.group_detail_avatar_failed, groupMutationMessageResId(GroupMutationMessage.AVATAR_FAILED))
    }

    @Test
    fun distinctAndNonZeroResIds() {
        val ids = GroupMutationMessage.entries.map { groupMutationMessageResId(it) }
        assertEquals(18, ids.toSet().size)
        assertTrue(ids.all { it != 0 })
    }
}
