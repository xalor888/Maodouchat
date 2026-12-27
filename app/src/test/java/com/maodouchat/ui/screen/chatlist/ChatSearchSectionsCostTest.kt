package com.maodouchat.ui.screen.chatlist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话内联搜索的分组结果必须在滚动/无关重组时复用。
 *
 * 改前三段 `filter` 直接写在 `LazyColumn` 的内容 lambda 里，那个 lambda 每次滚动、
 * 每次父级重组都会重新执行，于是每帧对全部会话重跑 3 遍过滤（`in Set` + isGroup 判定）。
 * 判据用实例同一性：`filter` 每次都返回新 List，同一输入拿到同一个实例才说明没重算。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatSearchSectionsCostTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun sectionsAreReusedAcrossUnrelatedRecomposition() {
        val chats = buildChats()
        var tick by mutableStateOf(0)
        var first: ChatSearchSections? = null
        var second: ChatSearchSections? = null

        compose.setContent {
            tick
            val sections = rememberChatSearchSections(chats, emptySet())
            if (first == null) first = sections else if (second == null) second = sections
        }
        compose.waitForIdle()
        tick++
        compose.waitForIdle()

        assertSame(
            "无关重组重新算了分组结果——滚动时每帧都会重跑 3 遍 filter",
            requireNotNull(first),
            requireNotNull(second),
        )
    }

    @Test
    fun filteringSemanticsAreUnchanged() {
        val chats = buildChats()
        val sections = buildChatSearchSections(chats, setOf("msg-hit", "group-hit"))

        assertEquals(
            "消息命中单独成组",
            listOf("msg-hit", "group-hit"),
            sections.messageMatches.map { it.id },
        )
        assertEquals(
            "私聊组只含未命中的非群会话",
            listOf("private-1", "private-2"),
            sections.directMatches.map { it.id },
        )
        assertEquals(
            "群组只含未命中的群会话",
            listOf("group-1"),
            sections.groupMatches.map { it.id },
        )
    }

    @Test
    fun changedMessageHitsProduceNewResult() {
        val chats = buildChats()
        val before = buildChatSearchSections(chats, emptySet())
        val after = buildChatSearchSections(chats, setOf("private-1"))
        assertNotSame("命中集合变了必须重算", before, after)
        assertEquals(listOf("private-1"), after.messageMatches.map { it.id })
    }

    @Test
    fun channelsAreGroupedSeparatelyFromGroupsAndDirectChats() {
        val chats = listOf(
            chat("private-1", isGroup = false, chatType = "DIRECT"),
            chat("group-1", isGroup = true, chatType = "GROUP"),
            chat("channel-grouped", isGroup = true, chatType = "CHANNEL"),
            chat("channel-flat", isGroup = false, chatType = "CHANNEL"),
            chat("channel-msg", isGroup = true, chatType = "CHANNEL"),
        )
        val sections = buildChatSearchSections(chats, setOf("channel-msg"))

        assertEquals(listOf("private-1"), sections.directMatches.map { it.id })
        assertEquals(listOf("group-1"), sections.groupMatches.map { it.id })
        assertEquals(listOf("channel-grouped", "channel-flat"), sections.channelMatches.map { it.id })
        assertEquals(listOf("channel-msg"), sections.messageMatches.map { it.id })
    }

    private fun buildChats(): List<Chat> = listOf(
        chat("private-1", isGroup = false),
        chat("private-2", isGroup = false),
        chat("group-1", isGroup = true),
        chat("msg-hit", isGroup = false),
        chat("group-hit", isGroup = true),
    )

    private fun chat(id: String, isGroup: Boolean, chatType: String = if (isGroup) "GROUP" else "DIRECT"): Chat = Chat(
        id = id,
        isGroup = isGroup,
        chatType = chatType,
        participants = listOf(User(id = "u-$id", name = "Name $id")),
        lastMessage = "hello",
        lastMessageTime = 1_000L,
    )
}
