package com.maodouchat.server

import com.maodouchat.server.plugins.ChannelCommentMentions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChannelCommentMentionsTest {

    @Test
    fun `extracts handles in order deduped and lowercased`() {
        assertEquals(
            listOf("alice", "bob"),
            ChannelCommentMentions.parse("cc @Alice 和 @bob 以及 @alice 再看一次"),
        )
    }

    @Test
    fun `ignores emails and short or illegal handles`() {
        assertTrue(ChannelCommentMentions.parse("mail me at a@b.com").isEmpty(), "邮箱里的 @b 不算提及")
        assertTrue(ChannelCommentMentions.parse("@ab 太短").isEmpty(), "小于 3 位不算用户名")
        assertTrue(ChannelCommentMentions.parse("@1abc 不能数字开头").isEmpty())
        assertTrue(ChannelCommentMentions.parse("没有提及").isEmpty())
        assertTrue(ChannelCommentMentions.parse("").isEmpty())
    }

    @Test
    fun `caps the number of mentions to avoid notification storms`() {
        val many = (1..30).joinToString(" ") { "@user$it" }
        assertEquals(ChannelCommentMentions.MAX_MENTIONS, ChannelCommentMentions.parse(many).size)
    }

    @Test
    fun `accepts underscores and long handles but rejects overlong ones`() {
        assertEquals(listOf("a_b_c"), ChannelCommentMentions.parse("hi @a_b_c"))
        val tooLong = "@" + "a".repeat(33)
        assertTrue(ChannelCommentMentions.parse(tooLong).isEmpty(), "超过 32 位不算用户名")
    }
}
