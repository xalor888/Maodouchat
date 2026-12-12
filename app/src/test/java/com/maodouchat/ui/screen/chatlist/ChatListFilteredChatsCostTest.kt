package com.maodouchat.ui.screen.chatlist

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 列表渲染性能基线：`ChatListUiState.filteredChats` 不能在**每次读取**时重跑 filter+sort。
 *
 * 背景：`filteredChats` 是 `get()` 计算属性，一次组合里会被读 4 次
 * （`ChatListScaffoldChrome.kt:76`、`ChatListContent.kt:293/354`、
 * `ChatListSearchModeOverlay.kt:171`）。每次读取都要对全部会话做 filter、
 * 搜索匹配和 `sortedWith`，会话越多越贵，而且滚动/输入时每帧都会重来一遍。
 *
 * 本测试把「一次状态只允许算一次」变成可断言的行为：同一个不可变 state 实例
 * 反复读取必须返回同一个列表实例。
 */
class ChatListFilteredChatsCostTest {

    @Test
    fun repeatedReadsReturnSameListInstance() {
        val state = ChatListUiState(
            chats = buildChats(40),
            unreadPriorityEnabled = true,
        )

        val first = state.filteredChats
        val second = state.filteredChats
        val third = state.filteredChats

        assertEquals("前置条件：过滤结果必须是全部 40 条", 40, first.size)
        assertSame(
            "重复读取 filteredChats 返回了新的 List 实例——说明每次访问都重跑了 filter+sort",
            first,
            second,
        )
        assertSame(
            "重复读取 filteredChats 返回了新的 List 实例——说明每次访问都重跑了 filter+sort",
            second,
            third,
        )
    }

    @Test
    fun filterAndSortSemanticsAreUnchanged() {
        val chats = buildChats(6) + listOf(
            chat(id = "pinned", lastMessageTime = 1L, pinnedAt = 99L),
            chat(id = "archived", lastMessageTime = 999L, archived = true),
        )
        val state = ChatListUiState(chats = chats, unreadPriorityEnabled = false)

        val ids = state.filteredChats.map { it.id }

        assertEquals("归档会话不应出现在未归档列表", false, ids.contains("archived"))
        assertEquals("置顶会话必须排第一", "pinned", ids.first())
        assertEquals("过滤后条数应为 6 条普通会话 + 1 条置顶", 7, ids.size)
    }

    private fun buildChats(count: Int): List<Chat> = List(count) { index ->
        chat(
            id = "chat-$index",
            lastMessageTime = 1_000L + index,
        )
    }

    private fun chat(
        id: String,
        lastMessageTime: Long,
        pinnedAt: Long = 0L,
        archived: Boolean = false,
    ): Chat = Chat(
        id = id,
        participants = listOf(User(id = "u-$id", name = "Name $id")),
        lastMessage = "hello",
        lastMessageTime = lastMessageTime,
        pinnedAt = pinnedAt,
        archived = archived,
    )
}
