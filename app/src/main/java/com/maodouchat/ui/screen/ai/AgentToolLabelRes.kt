package com.maodouchat.ui.screen.ai

import androidx.annotation.StringRes
import com.maodouchat.R
import com.maodouchat.domain.messaging.AgentToolNamePolicy

/**
 * 工具名的本地化映射。
 *
 * 工具状态条此前把内部工具名（`list_chats` 之类）直接拼进中文句子，UI 上出现
 * 「工具执行：list_chats（…）」。模型协议仍用英文工具名，只在展示层翻译。
 * 返回 0 表示没有对应文案，调用方回退「内部指令」或原始名。
 */
internal object AgentToolLabelRes {

    @StringRes
    fun of(toolName: String?): Int = when (toolName) {
        AgentToolNamePolicy.LIST_CHATS -> R.string.ai_tool_name_list_chats
        AgentToolNamePolicy.GET_CHAT_HISTORY -> R.string.ai_tool_name_get_chat_history
        AgentToolNamePolicy.SEARCH_MESSAGES -> R.string.ai_tool_name_search_messages
        AgentToolNamePolicy.GET_CHAT -> R.string.ai_tool_name_get_chat
        AgentToolNamePolicy.LIST_STARRED_MESSAGES -> R.string.ai_tool_name_list_starred_messages
        AgentToolNamePolicy.LIST_PINNED_MESSAGES -> R.string.ai_tool_name_list_pinned_messages
        AgentToolNamePolicy.SEND_TEXT_MESSAGE -> R.string.ai_tool_name_send_text_message
        AgentToolNamePolicy.UPDATE_CHAT -> R.string.ai_tool_name_update_chat
        AgentToolNamePolicy.SET_DRAFT -> R.string.ai_tool_name_set_draft
        AgentToolNamePolicy.STAR_MESSAGE -> R.string.ai_tool_name_star_message
        AgentToolNamePolicy.DELETE_LOCAL_MESSAGE -> R.string.ai_tool_name_delete_local_message
        AgentToolNamePolicy.SET_CONTACT_NICKNAME -> R.string.ai_tool_name_set_contact_nickname
        AgentToolNamePolicy.MARK_NOTIFICATION_READ -> R.string.ai_tool_name_mark_notification_read
        AgentToolNamePolicy.REVOKE_MESSAGE -> R.string.ai_tool_name_revoke_message
        AgentToolNamePolicy.REACT_TO_MESSAGE -> R.string.ai_tool_name_react_to_message
        AgentToolNamePolicy.PIN_MESSAGE -> R.string.ai_tool_name_pin_message
        AgentToolNamePolicy.CREATE_DIRECT_CHAT -> R.string.ai_tool_name_create_direct_chat
        AgentToolNamePolicy.CREATE_GROUP -> R.string.ai_tool_name_create_group
        AgentToolNamePolicy.RENAME_GROUP -> R.string.ai_tool_name_rename_group
        AgentToolNamePolicy.UPDATE_GROUP_ANNOUNCEMENT -> R.string.ai_tool_name_update_group_announcement
        AgentToolNamePolicy.ADD_GROUP_MEMBERS -> R.string.ai_tool_name_add_group_members
        AgentToolNamePolicy.REMOVE_GROUP_MEMBER -> R.string.ai_tool_name_remove_group_member
        AgentToolNamePolicy.MUTE_GROUP_MEMBER -> R.string.ai_tool_name_mute_group_member
        AgentToolNamePolicy.DELETE_CHAT -> R.string.ai_tool_name_delete_chat
        AgentToolNamePolicy.GET_CONTACTS -> R.string.ai_tool_name_get_contacts
        AgentToolNamePolicy.GET_ME -> R.string.ai_tool_name_get_me
        AgentToolNamePolicy.LIST_FRIEND_REQUESTS -> R.string.ai_tool_name_list_friend_requests
        AgentToolNamePolicy.LIST_FRIENDS -> R.string.ai_tool_name_list_friends
        AgentToolNamePolicy.SEARCH_USERS -> R.string.ai_tool_name_search_users
        AgentToolNamePolicy.LIST_POSTS -> R.string.ai_tool_name_list_posts
        AgentToolNamePolicy.GET_POST -> R.string.ai_tool_name_get_post
        AgentToolNamePolicy.LIST_POST_COMMENTS -> R.string.ai_tool_name_list_post_comments
        AgentToolNamePolicy.LIST_BLOCKED_USERS -> R.string.ai_tool_name_list_blocked_users
        AgentToolNamePolicy.SEND_FRIEND_REQUEST -> R.string.ai_tool_name_send_friend_request
        AgentToolNamePolicy.ACCEPT_FRIEND_REQUEST -> R.string.ai_tool_name_accept_friend_request
        AgentToolNamePolicy.REJECT_FRIEND_REQUEST -> R.string.ai_tool_name_reject_friend_request
        AgentToolNamePolicy.CANCEL_FRIEND_REQUEST -> R.string.ai_tool_name_cancel_friend_request
        AgentToolNamePolicy.REMOVE_FRIEND -> R.string.ai_tool_name_remove_friend
        AgentToolNamePolicy.BLOCK_USER -> R.string.ai_tool_name_block_user
        AgentToolNamePolicy.UNBLOCK_USER -> R.string.ai_tool_name_unblock_user
        AgentToolNamePolicy.CREATE_TEXT_POST -> R.string.ai_tool_name_create_text_post
        AgentToolNamePolicy.LIKE_POST -> R.string.ai_tool_name_like_post
        AgentToolNamePolicy.COMMENT_ON_POST -> R.string.ai_tool_name_comment_on_post
        AgentToolNamePolicy.DELETE_POST -> R.string.ai_tool_name_delete_post
        AgentToolNamePolicy.LIST_DRAFTS -> R.string.ai_tool_name_list_drafts
        AgentToolNamePolicy.GET_DRAFT -> R.string.ai_tool_name_get_draft
        AgentToolNamePolicy.LIST_LOCAL_TASKS -> R.string.ai_tool_name_list_local_tasks
        AgentToolNamePolicy.LIST_MISSED_CALLS -> R.string.ai_tool_name_list_missed_calls
        AgentToolNamePolicy.LIST_NOTIFICATIONS -> R.string.ai_tool_name_list_notifications
        AgentToolNamePolicy.CREATE_LOCAL_TASK -> R.string.ai_tool_name_create_local_task
        AgentToolNamePolicy.COMPLETE_LOCAL_TASK -> R.string.ai_tool_name_complete_local_task
        AgentToolNamePolicy.DELETE_LOCAL_TASK -> R.string.ai_tool_name_delete_local_task
        else -> 0
    }
}
