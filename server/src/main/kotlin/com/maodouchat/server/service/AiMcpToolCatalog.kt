package com.maodouchat.server.service

// 由 scripts/gen-ai-mcp-catalog.py 从 :domain:messaging 的 Agent*ToolCatalog 生成，
// 不要手改：改工具就重跑脚本（AiMcpCatalogParityTest 会盯着两边一致）。

enum class AiMcpRisk { READ, WRITE, SEND }

data class AiMcpParameter(
    val type: String,
    val description: String,
    val enumValues: List<String> = emptyList()
)

data class AiMcpTool(
    val name: String,
    val description: String,
    val parameters: Map<String, AiMcpParameter>,
    val required: List<String>,
    val risk: AiMcpRisk
)

val aiMcpTools: List<AiMcpTool> = listOf(
    AiMcpTool(
        name = "list_chats",
        description = "List local conversations (id, title, last preview). Secret chats are omitted. PIN-locked chats that are not unlocked in this process are omitted.",
        parameters = mapOf(
            "query" to AiMcpParameter("string", "Optional title/preview substring filter"),
        ),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "get_chat_history",
        description = "Read already-decrypted local messages for one chat, newest first. Secret chats are never readable. PIN-locked chats must be unlocked.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Local chat id"),
            "limit" to AiMcpParameter("integer", "How many messages, default 20, max 40"),
        ),
        required = listOf("chatId"),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "search_messages",
        description = "Keyword search over the on-device message index. Secret chats are excluded. PIN-locked chats are excluded unless already unlocked.",
        parameters = mapOf(
            "query" to AiMcpParameter("string", "Search query"),
            "limit" to AiMcpParameter("integer", "Max hits, default 12, max 20"),
        ),
        required = listOf("query"),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "get_contacts",
        description = "List local contacts (id, display name, status).",
        parameters = mapOf(
            "query" to AiMcpParameter("string", "Optional name substring"),
        ),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "get_me",
        description = "Read the signed-in account id and local profile if cached.",
        parameters = emptyMap(),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "get_chat",
        description = "Read one local conversation: title, mute/pin/archive/unread, last preview. PIN-locked chats must be unlocked.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Local chat id"),
        ),
        required = listOf("chatId"),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_starred_messages",
        description = "List locally starred messages. Secret chats are excluded.",
        parameters = mapOf(
            "limit" to AiMcpParameter("integer", "Max rows, default 20, max 40"),
        ),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_drafts",
        description = "List this account's unsent chat drafts.",
        parameters = emptyMap(),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "get_draft",
        description = "Read the unsent draft for one chat.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Local chat id"),
        ),
        required = listOf("chatId"),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_local_tasks",
        description = "List on-device AI task reminders.",
        parameters = mapOf(
            "limit" to AiMcpParameter("integer", "Max rows, default 20, max 40"),
        ),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_missed_calls",
        description = "List recent missed calls stored on this device.",
        parameters = mapOf(
            "limit" to AiMcpParameter("integer", "Max rows, default 12, max 30"),
        ),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_notifications",
        description = "List in-app notification-center items (messages, missed calls, posts, tasks).",
        parameters = mapOf(
            "limit" to AiMcpParameter("integer", "Max rows, default 20, max 40"),
        ),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "rewrite_text",
        description = "Rewrite the given draft locally using the configured model. Does not send a message.",
        parameters = mapOf(
            "text" to AiMcpParameter("string", "Draft to rewrite"),
            "mode" to AiMcpParameter("string", "polish | shorten | formal | gentle | casual | professional | expand | bullet | clarify | translate", listOf("polish", "shorten", "formal", "gentle", "casual", "professional", "expand", "bullet", "clarify", "translate")),
            "targetLanguage" to AiMcpParameter("string", "Target language when mode=translate"),
        ),
        required = listOf("text"),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "create_local_task",
        description = "Create a local AI task reminder (not a chat message).",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Chat to attach the task to"),
            "title" to AiMcpParameter("string", "Task title"),
            "dueText" to AiMcpParameter("string", "Human due date text"),
        ),
        required = listOf("chatId", "title"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "send_text_message",
        description = "Queue a plaintext text message locally; the existing E2EE outbox encrypts and delivers it. Always requires user approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Target chat id"),
            "text" to AiMcpParameter("string", "Message body"),
        ),
        required = listOf("chatId", "text"),
        risk = AiMcpRisk.SEND
    ),
    AiMcpTool(
        name = "update_chat",
        description = "Pin, mute, archive, or mark unread on a local conversation. Requires approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Local chat id"),
            "pinned" to AiMcpParameter("boolean", "true=pin, false=unpin"),
            "muted" to AiMcpParameter("boolean", "true=mute notifications"),
            "archived" to AiMcpParameter("boolean", "true=archive"),
            "markedUnread" to AiMcpParameter("boolean", "true=mark unread"),
        ),
        required = listOf("chatId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "set_draft",
        description = "Save or replace the unsent draft for a chat. Empty text clears it. Requires approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Local chat id"),
            "text" to AiMcpParameter("string", "Draft body; blank clears"),
        ),
        required = listOf("chatId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "star_message",
        description = "Star or unstar a local message, then sync the star flag. Secret chats are blocked. Requires approval.",
        parameters = mapOf(
            "messageId" to AiMcpParameter("string", "Message id"),
            "starred" to AiMcpParameter("boolean", "true=star, false=unstar"),
        ),
        required = listOf("messageId", "starred"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "complete_local_task",
        description = "Mark a local AI task completed or not. Requires approval.",
        parameters = mapOf(
            "taskId" to AiMcpParameter("string", "Task id"),
            "completed" to AiMcpParameter("boolean", "true=done"),
        ),
        required = listOf("taskId", "completed"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "delete_local_task",
        description = "Delete a local AI task reminder. Requires approval.",
        parameters = mapOf(
            "taskId" to AiMcpParameter("string", "Task id"),
        ),
        required = listOf("taskId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "set_contact_nickname",
        description = "Set a local contact remark. Does not change the other person's account name. Requires approval.",
        parameters = mapOf(
            "userId" to AiMcpParameter("string", "Contact user id"),
            "nickname" to AiMcpParameter("string", "Remark; blank clears"),
        ),
        required = listOf("userId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "delete_local_message",
        description = "Delete a message from this device only (not a server revoke). Requires approval.",
        parameters = mapOf(
            "messageId" to AiMcpParameter("string", "Message id"),
        ),
        required = listOf("messageId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "mark_notification_read",
        description = "Mark one in-app notification-center item read. Requires approval.",
        parameters = mapOf(
            "itemId" to AiMcpParameter("string", "Notification item id"),
        ),
        required = listOf("itemId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "list_pinned_messages",
        description = "List pinned messages in a chat via the existing pin API.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Chat id"),
        ),
        required = listOf("chatId"),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_friend_requests",
        description = "List incoming or outgoing friend requests.",
        parameters = mapOf(
            "direction" to AiMcpParameter("string", "incoming or outgoing", listOf("incoming", "outgoing")),
        ),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_friends",
        description = "List friends from the server.",
        parameters = emptyMap(),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "search_users",
        description = "Search users by name or id (server directory, not a dump).",
        parameters = mapOf(
            "query" to AiMcpParameter("string", "Name or id substring"),
            "limit" to AiMcpParameter("integer", "Max rows, default 20"),
        ),
        required = listOf("query"),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_posts",
        description = "List Explore feed posts the signed-in account can see.",
        parameters = mapOf(
            "limit" to AiMcpParameter("integer", "Max posts, default 20, max 40"),
        ),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "get_post",
        description = "Read one Explore post.",
        parameters = mapOf(
            "postId" to AiMcpParameter("string", "Post id"),
        ),
        required = listOf("postId"),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_post_comments",
        description = "List comments on an Explore post.",
        parameters = mapOf(
            "postId" to AiMcpParameter("string", "Post id"),
            "limit" to AiMcpParameter("integer", "Max comments, default 30"),
        ),
        required = listOf("postId"),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "list_blocked_users",
        description = "List blocked user ids.",
        parameters = emptyMap(),
        required = emptyList(),
        risk = AiMcpRisk.READ
    ),
    AiMcpTool(
        name = "revoke_message",
        description = "Revoke a message for everyone via the existing server revoke API. Requires approval.",
        parameters = mapOf(
            "messageId" to AiMcpParameter("string", "Message id"),
        ),
        required = listOf("messageId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "react_to_message",
        description = "Add or change an emoji reaction. Requires approval.",
        parameters = mapOf(
            "messageId" to AiMcpParameter("string", "Message id"),
            "emoji" to AiMcpParameter("string", "Emoji"),
        ),
        required = listOf("messageId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "pin_message",
        description = "Pin or unpin a chat message via the existing pin API. Requires approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Chat id"),
            "messageId" to AiMcpParameter("string", "Message id"),
        ),
        required = listOf("chatId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "send_friend_request",
        description = "Send a friend request. Requires approval.",
        parameters = mapOf(
            "userId" to AiMcpParameter("string", "Target user id"),
            "message" to AiMcpParameter("string", "Optional verification note"),
        ),
        required = listOf("userId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "accept_friend_request",
        description = "Accept an incoming friend request. Requires approval.",
        parameters = mapOf(
            "requestId" to AiMcpParameter("string", "Request id"),
        ),
        required = listOf("requestId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "reject_friend_request",
        description = "Reject an incoming friend request. Requires approval.",
        parameters = mapOf(
            "requestId" to AiMcpParameter("string", "Request id"),
        ),
        required = listOf("requestId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "cancel_friend_request",
        description = "Cancel an outgoing friend request. Requires approval.",
        parameters = mapOf(
            "requestId" to AiMcpParameter("string", "Request id"),
        ),
        required = listOf("requestId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "remove_friend",
        description = "Remove a friend. Requires approval.",
        parameters = mapOf(
            "userId" to AiMcpParameter("string", "Friend user id"),
        ),
        required = listOf("userId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "block_user",
        description = "Block a user. Requires approval.",
        parameters = mapOf(
            "userId" to AiMcpParameter("string", "User id"),
        ),
        required = listOf("userId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "unblock_user",
        description = "Unblock a user. Requires approval.",
        parameters = mapOf(
            "userId" to AiMcpParameter("string", "User id"),
        ),
        required = listOf("userId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "create_text_post",
        description = "Create a text Explore post (no images). Requires approval.",
        parameters = mapOf(
            "text" to AiMcpParameter("string", "Post body"),
            "visibility" to AiMcpParameter("string", "PUBLIC, CONTACTS, or PRIVATE", listOf("PUBLIC", "CONTACTS", "PRIVATE")),
        ),
        required = listOf("text"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "like_post",
        description = "Like or unlike an Explore post. Requires approval.",
        parameters = mapOf(
            "postId" to AiMcpParameter("string", "Post id"),
            "liked" to AiMcpParameter("boolean", "true=like, false=unlike"),
        ),
        required = listOf("postId", "liked"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "comment_on_post",
        description = "Comment on an Explore post. Requires approval.",
        parameters = mapOf(
            "postId" to AiMcpParameter("string", "Post id"),
            "text" to AiMcpParameter("string", "Comment body"),
        ),
        required = listOf("postId", "text"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "delete_post",
        description = "Delete an Explore post you own. Requires approval.",
        parameters = mapOf(
            "postId" to AiMcpParameter("string", "Post id"),
        ),
        required = listOf("postId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "create_direct_chat",
        description = "Open or create a 1:1 chat with a user. Requires approval.",
        parameters = mapOf(
            "userId" to AiMcpParameter("string", "Peer user id"),
        ),
        required = listOf("userId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "create_group",
        description = "Create a group with member ids. Requires approval.",
        parameters = mapOf(
            "name" to AiMcpParameter("string", "Group name"),
            "memberIds" to AiMcpParameter("string", "Comma-separated user ids"),
        ),
        required = listOf("name", "memberIds"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "rename_group",
        description = "Rename a group. Requires approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Group chat id"),
            "name" to AiMcpParameter("string", "New name"),
        ),
        required = listOf("chatId", "name"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "update_group_announcement",
        description = "Set group announcement. Requires approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Group chat id"),
            "announcement" to AiMcpParameter("string", "Announcement text"),
        ),
        required = listOf("chatId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "add_group_members",
        description = "Add members to a group. Requires approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Group chat id"),
            "memberIds" to AiMcpParameter("string", "Comma-separated user ids"),
        ),
        required = listOf("chatId", "memberIds"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "remove_group_member",
        description = "Remove a group member. Requires approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Group chat id"),
            "memberId" to AiMcpParameter("string", "Member user id"),
        ),
        required = listOf("chatId", "memberId"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "mute_group_member",
        description = "Mute a group member until unix-millis. 0 unmutes. Requires approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Group chat id"),
            "memberId" to AiMcpParameter("string", "Member user id"),
            "mutedUntil" to AiMcpParameter("integer", "Unix millis; 0 clears mute"),
        ),
        required = listOf("chatId", "memberId", "mutedUntil"),
        risk = AiMcpRisk.WRITE
    ),
    AiMcpTool(
        name = "delete_chat",
        description = "Delete a chat on the server for this account. Requires approval.",
        parameters = mapOf(
            "chatId" to AiMcpParameter("string", "Chat id"),
        ),
        required = listOf("chatId"),
        risk = AiMcpRisk.WRITE
    ),
)
