package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * P0-03 回归：会话列表搜索不得泄露密聊内容/草稿/FTS/邮箱，也不得因自己排在
 * participants[0] 就命中所有会话。
 *
 * 修复前 `filterVisibleChats` 的搜索对密聊和普通会话走同一分支：
 * - `chat.lastMessage`、`drafts`、`messageMatchedChatIds` 参与匹配；
 * - 参与者邮箱参与匹配；
 * - `participants` 不排除 `currentUserId`，搜自己名字命中所有会话。
 */
class ChatListVisibleChatsSecretSearchTest {

    private val me = User(id = "me", name = "Me")
    private val arthur = User(id = "peer", name = "Arthur", email = "arthur@example.com")

    private fun chat(
        id: String,
        participants: List<User> = listOf(me, arthur),
        lastMessage: String = "",
        groupName: String? = null,
        secret: Boolean = true,
    ) = Chat(
        id = id,
        participants = participants,
        lastMessage = lastMessage,
        groupName = groupName,
        chatType = if (secret) "SECRET" else "DIRECT",
    )

    private fun visible(
        chats: List<Chat>,
        searchQuery: String,
        selectedFolderId: String? = null,
        secretChatIds: Set<String> = emptySet(),
        lockedChatIds: Set<String> = emptySet(),
        messageMatchedChatIds: Set<String> = emptySet(),
        drafts: Map<String, ChatDraft> = emptyMap(),
    ): List<String> = ChatListVisibleChats.filterVisibleChats(
        chats = chats,
        showArchived = false,
        selectedFolderId = selectedFolderId,
        folders = emptyList(),
        secretChatIds = secretChatIds,
        lockedChatIds = lockedChatIds,
        searchQuery = searchQuery,
        messageMatchedChatIds = messageMatchedChatIds,
        drafts = drafts,
        unreadPriorityEnabled = true,
        currentUserId = me.id,
    ).map(Chat::id)

    @Test
    fun `secret chat body draft and fts never match`() {
        val secret = chat(id = "secret", lastMessage = "top-secret-body")
        val drafts = mapOf("secret" to ChatDraft("secret", "secret-draft", 1L))
        val folder = ChatFolderPolicy.SYSTEM_SECRET_ID

        assertEquals(emptyList(), visible(listOf(secret), "top-secret-body", selectedFolderId = folder))
        assertEquals(emptyList(), visible(listOf(secret), "secret-draft", selectedFolderId = folder, drafts = drafts))
        assertEquals(
            emptyList(),
            visible(listOf(secret), "zzz-no-title-hit", selectedFolderId = folder, messageMatchedChatIds = setOf("secret")),
        )
    }

    @Test
    fun `secret chat title and participant name still match`() {
        val named = chat(id = "secret-named", groupName = "Secret Room")
        val direct = chat(id = "secret-direct")
        val folder = ChatFolderPolicy.SYSTEM_SECRET_ID

        assertEquals(listOf("secret-named"), visible(listOf(named), "Secret Room", selectedFolderId = folder))
        assertEquals(listOf("secret-direct"), visible(listOf(direct), "Arthur", selectedFolderId = folder))
    }

    @Test
    fun `secret chat email never matches`() {
        val secret = chat(id = "secret")

        assertEquals(
            emptyList(),
            visible(listOf(secret), "arthur@example.com", selectedFolderId = ChatFolderPolicy.SYSTEM_SECRET_ID),
        )
    }

    @Test
    fun `searching your own name never matches`() {
        val normal = chat(id = "normal", participants = listOf(me, arthur), secret = false)
        val secret = chat(id = "secret")

        assertEquals(emptyList(), visible(listOf(normal), "Me"))
        assertEquals(
            emptyList(),
            visible(listOf(secret), "Me", selectedFolderId = ChatFolderPolicy.SYSTEM_SECRET_ID),
        )
    }

    @Test
    fun `self at participants index zero does not shadow the peer title`() {
        val secret = chat(id = "secret", participants = listOf(me, arthur))

        assertEquals(
            listOf("secret"),
            visible(listOf(secret), "Arthur", selectedFolderId = ChatFolderPolicy.SYSTEM_SECRET_ID),
            "participants[0] 是自己时仍应能按对端姓名命中共话",
        )
    }

    @Test
    fun `normal chat still matches email body and draft`() {
        val normal = chat(id = "normal", participants = listOf(me, arthur), lastMessage = "hello-body", secret = false)
        val drafts = mapOf("normal" to ChatDraft("normal", "hello-draft", 1L))

        assertEquals(listOf("normal"), visible(listOf(normal), "arthur@example.com"))
        assertEquals(listOf("normal"), visible(listOf(normal), "hello-body"))
        assertEquals(listOf("normal"), visible(listOf(normal), "hello-draft", drafts = drafts))
    }

    @Test
    fun `secret chat id set applies the same restrictions without chatType`() {
        val directType = chat(id = "secret-by-id", lastMessage = "hidden-body", secret = false)

        assertEquals(
            emptyList(),
            visible(
                listOf(directType),
                "hidden-body",
                selectedFolderId = ChatFolderPolicy.SYSTEM_SECRET_ID,
                secretChatIds = setOf("secret-by-id"),
            ),
        )
        assertEquals(
            listOf("secret-by-id"),
            visible(
                listOf(directType),
                "Arthur",
                selectedFolderId = ChatFolderPolicy.SYSTEM_SECRET_ID,
                secretChatIds = setOf("secret-by-id"),
            ),
        )
    }
}
