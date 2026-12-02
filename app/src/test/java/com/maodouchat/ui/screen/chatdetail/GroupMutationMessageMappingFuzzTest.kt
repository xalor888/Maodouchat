// Fuzz / random-oracle tests for groupMutationMessageResId (checklist line 931,
// 232nd block). Test-only, zero production changes. Oracle is the hand-written
// enum -> R.string table read from the production file; the pinned test nails
// all 48 entries so a swapped resource shows up even if the random draw misses it.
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
    GroupMutationMessage.ERROR_PERMISSION_DENIED -> R.string.group_error_permission_denied
    GroupMutationMessage.ERROR_ACTOR_NOT_MEMBER -> R.string.group_error_actor_not_member
    GroupMutationMessage.ERROR_TARGET_NOT_MEMBER -> R.string.group_error_target_not_member
    GroupMutationMessage.ERROR_OWNER_PROTECTED -> R.string.group_error_owner_protected
    GroupMutationMessage.ERROR_ADMIN_PEER_PROTECTED -> R.string.group_error_admin_peer_protected
    GroupMutationMessage.ERROR_MEMBER_BLOCKED -> R.string.group_error_member_blocked
    GroupMutationMessage.ERROR_USER_NOT_FOUND -> R.string.group_error_user_not_found
    GroupMutationMessage.ERROR_MEMBER_LIMIT -> R.string.group_error_member_limit
    GroupMutationMessage.ERROR_OWNER_TRANSFER_REQUIRED -> R.string.group_error_owner_transfer_required
    GroupMutationMessage.ERROR_SELF_ACTION -> R.string.group_error_self_action
    GroupMutationMessage.ERROR_GROUP_NOT_FOUND -> R.string.group_error_not_found
    GroupMutationMessage.ERROR_ROLE_INVALID -> R.string.group_error_role_invalid
    GroupMutationMessage.ERROR_NAME_INVALID -> R.string.group_error_name_invalid
    GroupMutationMessage.ERROR_ANNOUNCEMENT_TOO_LONG -> R.string.group_error_announcement_too_long
    GroupMutationMessage.ERROR_MUTE_TOO_LONG -> R.string.group_error_mute_too_long
    GroupMutationMessage.ERROR_AVATAR_INVALID -> R.string.group_error_avatar_invalid
    GroupMutationMessage.ERROR_AVATAR_RATE_LIMITED -> R.string.group_error_avatar_rate_limited
    GroupMutationMessage.ERROR_MEMBERS_INVALID -> R.string.group_error_members_invalid
    GroupMutationMessage.ERROR_MEMBERS_TOO_MANY -> R.string.group_error_members_too_many
    GroupMutationMessage.ERROR_NICKNAME_TOO_LONG -> R.string.group_error_nickname_too_long
    GroupMutationMessage.ERROR_TITLE_TOO_LONG -> R.string.group_error_title_too_long
    GroupMutationMessage.ERROR_CONFLICT -> R.string.group_error_conflict
    GroupMutationMessage.DISSOLVE_SUCCESS -> R.string.group_dissolve_success
    GroupMutationMessage.DISSOLVE_FAILED -> R.string.group_dissolve_failed
    GroupMutationMessage.DISSOLVE_NOT_OWNER -> R.string.group_dissolve_not_owner
    GroupMutationMessage.DISSOLVE_CONFIRMATION_REQUIRED -> R.string.group_dissolve_confirmation_required
    GroupMutationMessage.MEMBER_LIMIT_UPDATED -> R.string.group_member_limit_updated
    GroupMutationMessage.MEMBER_LIMIT_INVALID -> R.string.group_member_limit_invalid
    GroupMutationMessage.MEMBER_LIMIT_NO_PERMISSION -> R.string.group_member_limit_no_permission
    GroupMutationMessage.MEMBER_LIMIT_FAILED -> R.string.group_member_limit_failed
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
        assertEquals(48, GroupMutationMessage.entries.size)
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
        assertEquals(R.string.group_error_permission_denied, groupMutationMessageResId(GroupMutationMessage.ERROR_PERMISSION_DENIED))
        assertEquals(R.string.group_error_actor_not_member, groupMutationMessageResId(GroupMutationMessage.ERROR_ACTOR_NOT_MEMBER))
        assertEquals(R.string.group_error_target_not_member, groupMutationMessageResId(GroupMutationMessage.ERROR_TARGET_NOT_MEMBER))
        assertEquals(R.string.group_error_owner_protected, groupMutationMessageResId(GroupMutationMessage.ERROR_OWNER_PROTECTED))
        assertEquals(R.string.group_error_admin_peer_protected, groupMutationMessageResId(GroupMutationMessage.ERROR_ADMIN_PEER_PROTECTED))
        assertEquals(R.string.group_error_member_blocked, groupMutationMessageResId(GroupMutationMessage.ERROR_MEMBER_BLOCKED))
        assertEquals(R.string.group_error_user_not_found, groupMutationMessageResId(GroupMutationMessage.ERROR_USER_NOT_FOUND))
        assertEquals(R.string.group_error_member_limit, groupMutationMessageResId(GroupMutationMessage.ERROR_MEMBER_LIMIT))
        assertEquals(R.string.group_error_owner_transfer_required, groupMutationMessageResId(GroupMutationMessage.ERROR_OWNER_TRANSFER_REQUIRED))
        assertEquals(R.string.group_error_self_action, groupMutationMessageResId(GroupMutationMessage.ERROR_SELF_ACTION))
        assertEquals(R.string.group_error_not_found, groupMutationMessageResId(GroupMutationMessage.ERROR_GROUP_NOT_FOUND))
        assertEquals(R.string.group_error_role_invalid, groupMutationMessageResId(GroupMutationMessage.ERROR_ROLE_INVALID))
        assertEquals(R.string.group_error_name_invalid, groupMutationMessageResId(GroupMutationMessage.ERROR_NAME_INVALID))
        assertEquals(R.string.group_error_announcement_too_long, groupMutationMessageResId(GroupMutationMessage.ERROR_ANNOUNCEMENT_TOO_LONG))
        assertEquals(R.string.group_error_mute_too_long, groupMutationMessageResId(GroupMutationMessage.ERROR_MUTE_TOO_LONG))
        assertEquals(R.string.group_error_avatar_invalid, groupMutationMessageResId(GroupMutationMessage.ERROR_AVATAR_INVALID))
        assertEquals(R.string.group_error_avatar_rate_limited, groupMutationMessageResId(GroupMutationMessage.ERROR_AVATAR_RATE_LIMITED))
        assertEquals(R.string.group_error_members_invalid, groupMutationMessageResId(GroupMutationMessage.ERROR_MEMBERS_INVALID))
        assertEquals(R.string.group_error_members_too_many, groupMutationMessageResId(GroupMutationMessage.ERROR_MEMBERS_TOO_MANY))
        assertEquals(R.string.group_error_nickname_too_long, groupMutationMessageResId(GroupMutationMessage.ERROR_NICKNAME_TOO_LONG))
        assertEquals(R.string.group_error_title_too_long, groupMutationMessageResId(GroupMutationMessage.ERROR_TITLE_TOO_LONG))
        assertEquals(R.string.group_error_conflict, groupMutationMessageResId(GroupMutationMessage.ERROR_CONFLICT))
        assertEquals(R.string.group_dissolve_success, groupMutationMessageResId(GroupMutationMessage.DISSOLVE_SUCCESS))
        assertEquals(R.string.group_dissolve_failed, groupMutationMessageResId(GroupMutationMessage.DISSOLVE_FAILED))
        assertEquals(R.string.group_dissolve_not_owner, groupMutationMessageResId(GroupMutationMessage.DISSOLVE_NOT_OWNER))
        assertEquals(R.string.group_dissolve_confirmation_required, groupMutationMessageResId(GroupMutationMessage.DISSOLVE_CONFIRMATION_REQUIRED))
        assertEquals(R.string.group_member_limit_updated, groupMutationMessageResId(GroupMutationMessage.MEMBER_LIMIT_UPDATED))
        assertEquals(R.string.group_member_limit_invalid, groupMutationMessageResId(GroupMutationMessage.MEMBER_LIMIT_INVALID))
        assertEquals(R.string.group_member_limit_no_permission, groupMutationMessageResId(GroupMutationMessage.MEMBER_LIMIT_NO_PERMISSION))
        assertEquals(R.string.group_member_limit_failed, groupMutationMessageResId(GroupMutationMessage.MEMBER_LIMIT_FAILED))
    }

    @Test
    fun distinctAndNonZeroResIds() {
        val ids = GroupMutationMessage.entries.map { groupMutationMessageResId(it) }
        assertEquals(48, ids.toSet().size)
        assertTrue(ids.all { it != 0 })
    }
}
