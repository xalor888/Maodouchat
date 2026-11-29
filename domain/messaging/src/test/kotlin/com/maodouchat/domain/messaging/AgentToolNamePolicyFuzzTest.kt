// Fuzz / random-oracle tests for AgentToolNamePolicy (checklist line 931,
// 229th block). Test-only, zero production changes. Oracle is hand-written:
// the registry read from the production file, split into its three clusters.
package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val MESSAGE_TOOLS_229C = listOf(
    "list_chats", "get_chat_history", "search_messages", "get_chat",
    "list_starred_messages", "list_pinned_messages", "send_text_message",
    "update_chat", "set_draft", "star_message", "delete_local_message",
    "set_contact_nickname", "mark_notification_read", "revoke_message",
    "react_to_message", "pin_message", "create_direct_chat", "create_group",
    "rename_group", "update_group_announcement", "add_group_members",
    "remove_group_member", "mute_group_member", "delete_chat"
)

private val SOCIAL_TOOLS_229C = listOf(
    "get_contacts", "get_me", "list_friend_requests", "list_friends",
    "search_users", "list_posts", "get_post", "list_post_comments",
    "list_blocked_users", "send_friend_request", "accept_friend_request",
    "reject_friend_request", "cancel_friend_request", "remove_friend",
    "block_user", "unblock_user", "create_text_post", "like_post",
    "comment_on_post", "delete_post"
)

private val TASK_TOOLS_229C = listOf(
    "list_drafts", "get_draft", "list_local_tasks", "list_missed_calls",
    "list_notifications", "create_local_task", "complete_local_task",
    "delete_local_task"
)

private val ALL_TOOLS_229C = MESSAGE_TOOLS_229C + SOCIAL_TOOLS_229C + TASK_TOOLS_229C

private val TOOL_NAME_229C = Regex("^[a-z][a-z0-9_]*$")

class AgentToolNamePolicyFuzzTest {

    @Test
    fun randomToolNamesAreWellFormed() {
        val r = Random(229301)
        repeat(300) {
            val name = ALL_TOOLS_229C[r.nextInt(ALL_TOOLS_229C.size)]
            assertTrue(TOOL_NAME_229C.matches(name), name)
            assertTrue("__" !in name, name)
            assertTrue(!name.startsWith("_") && !name.endsWith("_"), name)
        }
    }

    @Test
    fun toolNameClustersPartition() {
        assertEquals(24, MESSAGE_TOOLS_229C.size)
        assertEquals(20, SOCIAL_TOOLS_229C.size)
        assertEquals(8, TASK_TOOLS_229C.size)
        assertEquals(52, ALL_TOOLS_229C.size)
        assertEquals(52, ALL_TOOLS_229C.toSet().size)
        assertTrue(MESSAGE_TOOLS_229C.intersect(SOCIAL_TOOLS_229C.toSet()).isEmpty())
        assertTrue(MESSAGE_TOOLS_229C.intersect(TASK_TOOLS_229C.toSet()).isEmpty())
        assertTrue(SOCIAL_TOOLS_229C.intersect(TASK_TOOLS_229C.toSet()).isEmpty())
    }

    @Test
    fun pinnedToolNameValues() {
        val policy = AgentToolNamePolicy
        val actual = listOf(
            policy.LIST_CHATS, policy.GET_CHAT_HISTORY, policy.SEARCH_MESSAGES,
            policy.GET_CHAT, policy.LIST_STARRED_MESSAGES, policy.LIST_PINNED_MESSAGES,
            policy.SEND_TEXT_MESSAGE, policy.UPDATE_CHAT, policy.SET_DRAFT,
            policy.STAR_MESSAGE, policy.DELETE_LOCAL_MESSAGE, policy.SET_CONTACT_NICKNAME,
            policy.MARK_NOTIFICATION_READ, policy.REVOKE_MESSAGE, policy.REACT_TO_MESSAGE,
            policy.PIN_MESSAGE, policy.CREATE_DIRECT_CHAT, policy.CREATE_GROUP,
            policy.RENAME_GROUP, policy.UPDATE_GROUP_ANNOUNCEMENT, policy.ADD_GROUP_MEMBERS,
            policy.REMOVE_GROUP_MEMBER, policy.MUTE_GROUP_MEMBER, policy.DELETE_CHAT
        )
        assertEquals(MESSAGE_TOOLS_229C, actual)
        val social = listOf(
            policy.GET_CONTACTS, policy.GET_ME, policy.LIST_FRIEND_REQUESTS,
            policy.LIST_FRIENDS, policy.SEARCH_USERS, policy.LIST_POSTS,
            policy.GET_POST, policy.LIST_POST_COMMENTS, policy.LIST_BLOCKED_USERS,
            policy.SEND_FRIEND_REQUEST, policy.ACCEPT_FRIEND_REQUEST,
            policy.REJECT_FRIEND_REQUEST, policy.CANCEL_FRIEND_REQUEST,
            policy.REMOVE_FRIEND, policy.BLOCK_USER, policy.UNBLOCK_USER,
            policy.CREATE_TEXT_POST, policy.LIKE_POST, policy.COMMENT_ON_POST,
            policy.DELETE_POST
        )
        assertEquals(SOCIAL_TOOLS_229C, social)
        val tasks = listOf(
            policy.LIST_DRAFTS, policy.GET_DRAFT, policy.LIST_LOCAL_TASKS,
            policy.LIST_MISSED_CALLS, policy.LIST_NOTIFICATIONS,
            policy.CREATE_LOCAL_TASK, policy.COMPLETE_LOCAL_TASK,
            policy.DELETE_LOCAL_TASK
        )
        assertEquals(TASK_TOOLS_229C, tasks)
        // Every value is just its constant name lowercased.
        assertEquals(52, (actual + social + tasks).toSet().size)
    }

    @Test
    fun toolNamesDistinct() {
        assertEquals(52, ALL_TOOLS_229C.toSet().size)
        assertEquals(ALL_TOOLS_229C.sorted(), ALL_TOOLS_229C.distinct().sorted())
    }
}
