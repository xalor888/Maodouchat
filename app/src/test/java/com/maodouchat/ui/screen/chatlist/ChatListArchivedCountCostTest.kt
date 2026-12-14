package com.maodouchat.ui.screen.chatlist

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 归档计数必须每个 state 实例只算一次。
 *
 * 改前列表顶部「已归档」入口的数量写成 `state.chats.count { it.archived }`，直接放在
 * `LazyColumn` 的内容 lambda 里——那个 lambda 每次列表重组都会重新执行，于是每次
 * 都全量扫一遍会话。和 `filteredChats`/`folderUnreadCounts` 一样缓存到 state 上之后，
 * 同一个不可变 state 反复读取只应该算一次。
 *
 * 判据：用一个「数被遍历了几次」的 List 包装，断言多次读取只触发一次遍历。
 */
class ChatListArchivedCountCostTest {

    @Test
    fun archivedCountIsComputedOncePerStateInstance() {
        val chats = CountingList(buildChats(20))
        val state = ChatListUiState(chats = chats)

        repeat(5) { state.archivedChatCount }

        assertEquals("每次都全量扫描了会话——应缓存到 state 实例上", 1, chats.iterationCount)
    }

    @Test
    fun archivedCountMatchesSemantics() {
        val chats = buildChats(4) + listOf(
            chat("a1", archived = true),
            chat("a2", archived = true),
            chat("a3", archived = false),
        )
        val state = ChatListUiState(chats = chats)
        assertEquals(2, state.archivedChatCount)
    }

    @Test
    fun emptyListHasZeroArchived() {
        assertEquals(0, ChatListUiState(chats = emptyList()).archivedChatCount)
    }

    private class CountingList(private val delegate: List<Chat>) : List<Chat> by delegate {
        var iterationCount = 0
            private set

        override fun iterator(): Iterator<Chat> {
            iterationCount++
            return delegate.iterator()
        }
    }

    private fun buildChats(n: Int): List<Chat> = List(n) { index ->
        chat("c$index", archived = false)
    }

    private fun chat(id: String, archived: Boolean): Chat = Chat(
        id = id,
        participants = listOf(User(id = "u-$id", name = "Name $id")),
        lastMessage = "hello",
        lastMessageTime = 1_000L,
        archived = archived,
    )
}
