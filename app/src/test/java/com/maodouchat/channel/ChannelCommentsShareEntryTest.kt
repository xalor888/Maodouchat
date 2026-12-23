package com.maodouchat.channel

import com.maodouchat.domain.groups.ChannelPostDiscussionMirrorPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * B8「分享到讨论群」入口的**可见性与回调**约定。
 *
 * 真正的 UI（Compose）在 `ChannelCommentsSheet`：`onShareToDiscussionGroup == null` 时不渲染按钮。
 * 这里覆盖两件可纯 JVM 验证的事：
 * 1. 可见性由 domain 策略决定（`decision is Mirror` ⇔ 应当显示按钮）；
 * 2. 点击后确实调用到协调器、且失败不会抛出。
 */
class ChannelCommentsShareEntryTest {

    private val translate: (String) -> String = { "📣 新帖：{preview}" }

    private fun visible(enabled: Boolean = true, groupId: String? = "grp-1", preview: String? = "3.0 发布", admin: Boolean = true): Boolean =
        ChannelPostDiscussionMirrorPolicy.decide(
            mirrorEnabled = enabled,
            discussionGroupId = groupId,
            postPreview = preview,
            senderIsChannelAdmin = admin,
            translate = translate,
        ) is ChannelPostDiscussionMirrorPolicy.Decision.Mirror

    @Test
    fun `entry is shown only when the domain policy would actually mirror`() {
        assertTrue(visible(), "绑定讨论群 + 有预览 → 显示入口")
        assertEquals(false, visible(groupId = null), "未绑定讨论群 → 不显示")
        assertEquals(false, visible(preview = "  "), "无正文预览 → 不显示")
        assertEquals(false, visible(enabled = false), "总开关关闭 → 不显示")
    }

    @Test
    fun `tap delegates to coordinator and swallows send failures`() {
        val sent = mutableListOf<Pair<String, String>>()
        val coordinator = ChannelPostMirrorCoordinator(
            mirrorEnabled = { true },
            discussionGroupId = "grp-1",
            senderIsChannelAdmin = true,
            translate = translate,
            sendGroupMessage = { g, t -> sent += g to t; Result.failure(IllegalStateException("offline")) },
            logWarn = { },
        )
        var decision: ChannelPostDiscussionMirrorPolicy.Decision? = null
        kotlinx.coroutines.test.runTest { decision = coordinator.onPostPublished("3.0 发布") }
        assertIs<ChannelPostDiscussionMirrorPolicy.Decision.Mirror>(decision)
        assertEquals(listOf("grp-1" to "📣 新帖：3.0 发布"), sent)
    }

    @Test
    fun `no group bound means coordinator never sends`() {
        val sent = mutableListOf<Pair<String, String>>()
        val coordinator = ChannelPostMirrorCoordinator(
            mirrorEnabled = { true },
            discussionGroupId = null,
            senderIsChannelAdmin = true,
            translate = translate,
            sendGroupMessage = { g, t -> sent += g to t; Result.success(Unit) },
            logWarn = { },
        )
        var decision: ChannelPostDiscussionMirrorPolicy.Decision? = null
        kotlinx.coroutines.test.runTest { decision = coordinator.onPostPublished("3.0 发布") }
        assertNull((decision as? ChannelPostDiscussionMirrorPolicy.Decision.Mirror)?.groupId)
        assertTrue(sent.isEmpty())
    }
}
