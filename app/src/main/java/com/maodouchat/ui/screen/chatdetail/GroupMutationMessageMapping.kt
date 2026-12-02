package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import com.maodouchat.domain.groups.GroupMutationMessage

/** domain 侧 GroupMutationMessage 到 app 字符串资源的映射。 */
internal fun groupMutationMessageResId(message: GroupMutationMessage): Int = when (message) {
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
