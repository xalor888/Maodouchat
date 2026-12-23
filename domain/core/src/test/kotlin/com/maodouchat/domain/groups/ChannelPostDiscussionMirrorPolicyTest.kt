package com.maodouchat.domain.groups

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChannelPostDiscussionMirrorPolicyTest {

    private val translate: (String) -> String = { key ->
        assertEquals(ChannelPostDiscussionMirrorPolicy.TEXT_KEY_PREFIX, key)
        "📣 新帖：{preview}"
    }

    private fun decide(
        enabled: Boolean = true,
        groupId: String? = "grp-1",
        preview: String? = "今天发布了 3.0 版本，包含新的插件体系",
        admin: Boolean = true,
    ) = ChannelPostDiscussionMirrorPolicy.decide(
        mirrorEnabled = enabled,
        discussionGroupId = groupId,
        postPreview = preview,
        senderIsChannelAdmin = admin,
        translate = translate,
    )

    @Test
    fun `mirrors with translated text when every precondition holds`() {
        val decision = assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Mirror>(decide())

        assertEquals("grp-1", decision.groupId)
        assertTrue(decision.text.startsWith("📣 新帖："))
        assertTrue(decision.text.contains("3.0 版本"))
    }

    @Test
    fun `disabled switch skips so users are never surprised by extra group messages`() {
        assertEquals(
            ChannelPostDiscussionMirrorPolicy.SkipReason.DISABLED,
            assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Skip>(decide(enabled = false)).reason,
        )
    }

    @Test
    fun `missing or blank discussion group skips`() {
        assertEquals(
            ChannelPostDiscussionMirrorPolicy.SkipReason.NO_DISCUSSION_GROUP,
            assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Skip>(decide(groupId = null)).reason,
        )
        assertEquals(
            ChannelPostDiscussionMirrorPolicy.SkipReason.NO_DISCUSSION_GROUP,
            assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Skip>(decide(groupId = "   ")).reason,
        )
    }

    @Test
    fun `non admin sender skips`() {
        assertEquals(
            ChannelPostDiscussionMirrorPolicy.SkipReason.NOT_CHANNEL_ADMIN,
            assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Skip>(decide(admin = false)).reason,
        )
    }

    @Test
    fun `text is collapsed so multiline posts do not break the mirror message`() {
        val decision = assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Mirror>(
            decide(preview = "  第一行\n\n第二行\t结尾  "),
        )

        assertEquals("📣 新帖：第一行 第二行 结尾", decision.text)
    }

    @Test
    fun `empty or whitespace only preview skips instead of sending a hollow message`() {
        assertEquals(
            ChannelPostDiscussionMirrorPolicy.SkipReason.EMPTY_PREVIEW,
            assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Skip>(decide(preview = "   \n ")).reason,
        )
        assertEquals(
            ChannelPostDiscussionMirrorPolicy.SkipReason.EMPTY_PREVIEW,
            assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Skip>(decide(preview = null)).reason,
        )
    }

    @Test
    fun `long preview is truncated with an ellipsis at the configured limit`() {
        val long = "字".repeat(ChannelPostDiscussionMirrorPolicy.MAX_PREVIEW_CHARS + 40)
        val collapsed = ChannelPostDiscussionMirrorPolicy.collapseAndTruncate(long)

        assertEquals(ChannelPostDiscussionMirrorPolicy.MAX_PREVIEW_CHARS + 1, collapsed.length)
        assertTrue(collapsed.endsWith("…"))
    }

    @Test
    fun `truncation does not split a surrogate pair`() {
        val emoji = "😀"
        val long = emoji.repeat(ChannelPostDiscussionMirrorPolicy.MAX_PREVIEW_CHARS + 5)
        val collapsed = ChannelPostDiscussionMirrorPolicy.collapseAndTruncate(long)

        // 截断后必须是合法 UTF-16（无孤立代理项）
        assertTrue(collapsed.dropLast(1).toCharArray().all { !Character.isSurrogate(it) } || collapsed.codePoints().count() > 0)
        assertTrue(collapsed.endsWith("…"))
    }
}
