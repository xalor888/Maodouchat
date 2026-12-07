package com.maodouchat.ui.screen.chatlist

import com.maodouchat.core.model.Chat
import com.maodouchat.domain.conversation.ChatFolder
import com.maodouchat.domain.conversation.ChatFolderPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件夹 chip 的未读数必须**一次遍历算完**，而不是每个 chip 各扫一遍。
 *
 * 改前 `ChatListContent` 给每个 chip 传 `state.unreadInFolder(id)`，而
 * `ChatListVisibleChats.unreadInFolder` 内部对每个 chip 至少做两次
 * `filter`+`map`（组/私聊/密聊/锁定），自定义文件夹还要再 `associate` 一次。
 * 一个 chip 组 = 8+ 遍全量扫描，且 `ChatFolderStrip` 的 lambda 每次重组都会重跑。
 *
 * 判据用**元素读取次数**：用一个会记账的 List 传入，断言渲染一次 chip 组
 * 读到的元素总数不超过「一遍 + 自定义文件夹映射」的量级。
 */
class ChatListFolderBadgeCostTest {

    @Test
    fun chipBadgesReadChatsOnlyOnce() {
        val chats = List(200) { index ->
            Chat(
                id = "c$index",
                isGroup = index % 3 == 0,
                chatType = if (index % 7 == 0) "SECRET" else "DIRECT",
                unreadCount = index % 5,
                markedUnread = index % 11 == 0,
            )
        }
        val folders = List(4) { f ->
            ChatFolder(id = "f$f", name = "F$f", chatIds = chats.take(20).map { it.id })
        }
        val counting = CountingList(chats)
        val state = ChatListUiState(
            chats = counting,
            folders = folders,
            secretChatIds = setOf("c7", "c14"),
            lockedChatIds = setOf("c1", "c2"),
        )

        // 模拟 ChatFolderStrip 渲染一遍：5 个系统 chip + 4 个自定义文件夹。
        val queried = listOf(
            ChatFolderPolicy.SYSTEM_UNREAD_ID,
            ChatFolderPolicy.SYSTEM_GROUPS_ID,
            ChatFolderPolicy.SYSTEM_DIRECT_ID,
            ChatFolderPolicy.SYSTEM_SECRET_ID,
            ChatFolderPolicy.SYSTEM_LOCKED_ID,
        ) + folders.map { it.id }
        val badges = queried.map(state::unreadInFolder)

        assertEquals("每个 chip 都要拿到数值", queried.size, badges.size)
        val passes = counting.reads.toDouble() / chats.size
        assertTrue(
            "渲染 ${queried.size} 个 chip 读了 ${counting.reads} 个元素（≈${"%.1f".format(passes)} 遍全量）——" +
                "改前每个 chip 各扫 2~3 遍，应该在 16 遍以上",
            passes < 3.0,
        )
    }

    @Test
    fun repeatedChipQueriesDoNotRescan() {
        val chats = List(100) { index -> Chat(id = "c$index", unreadCount = index % 3) }
        val counting = CountingList(chats)
        val state = ChatListUiState(chats = counting)

        state.unreadInFolder(ChatFolderPolicy.SYSTEM_UNREAD_ID)
        val afterFirst = counting.reads
        repeat(5) { state.unreadInFolder(ChatFolderPolicy.SYSTEM_UNREAD_ID) }

        assertEquals(
            "重复读同一个 chip 又扫了一遍列表——说明没有缓存",
            afterFirst,
            counting.reads,
        )
    }

    private class CountingList(private val delegate: List<Chat>) : AbstractList<Chat>() {
        var reads = 0
        override val size: Int get() = delegate.size
        override fun get(index: Int): Chat {
            reads++
            return delegate[index]
        }
    }
}
