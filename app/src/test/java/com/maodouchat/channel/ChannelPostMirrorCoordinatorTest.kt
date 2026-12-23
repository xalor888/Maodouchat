package com.maodouchat.channel

import com.maodouchat.domain.groups.ChannelPostDiscussionMirrorPolicy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChannelPostMirrorCoordinatorTest {

    private val sent = mutableListOf<Pair<String, String>>()
    private val warnings = mutableListOf<String>()

    private fun coordinator(
        enabled: Boolean = true,
        groupId: String? = "grp-1",
        admin: Boolean = true,
        sender: suspend (String, String) -> Result<Unit> = { g, t -> sent += g to t; Result.success(Unit) },
    ) = ChannelPostMirrorCoordinator(
        mirrorEnabled = { enabled },
        discussionGroupId = groupId,
        senderIsChannelAdmin = admin,
        translate = { "📣 新帖：{preview}" },
        sendGroupMessage = sender,
        logWarn = { warnings += it },
    )

    @Test
    fun `mirrors into the bound group when enabled and sender is channel admin`() = runTest {
        val decision = assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Mirror>(
            coordinator().onPostPublished("3.0 发布"),
        )

        assertEquals("grp-1", decision.groupId)
        assertEquals(listOf("grp-1" to "📣 新帖：3.0 发布"), sent)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `disabled switch never touches the send channel`() = runTest {
        val decision = assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Skip>(
            coordinator(enabled = false).onPostPublished("3.0 发布"),
        )

        assertEquals(ChannelPostDiscussionMirrorPolicy.SkipReason.DISABLED, decision.reason)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `sender failure is swallowed and logged instead of breaking the post`() = runTest {
        val decision = coordinator(sender = { _, _ -> Result.failure(IllegalStateException("offline")) })
            .onPostPublished("3.0 发布")

        assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Mirror>(decision)
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("IllegalStateException"))
    }

    @Test
    fun `throwing sender is swallowed too`() = runTest {
        val decision = coordinator(sender = { _, _ -> throw RuntimeException("boom") }).onPostPublished("3.0 发布")

        assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Mirror>(decision)
        assertTrue(warnings.single().contains("RuntimeException"))
    }
}
