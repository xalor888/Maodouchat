package com.maodouchat.server.plugins

import com.maodouchat.server.repository.ChannelDirectorySort
import com.maodouchat.server.repository.PublicChannelDirectoryPage
import com.maodouchat.server.repository.PublicChannelMetadata
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PublicChannelHtmlFuzzTest {

    private fun channel(
        id: String = "c1",
        username: String = "maodou_news",
        name: String = "Maodou News",
        description: String? = "Line 1\nLine 2",
        avatar: String? = "https://cdn.example.com/ch.png",
        subscriberCount: Int = 42,
    ) = PublicChannelMetadata(
        id = id,
        username = username,
        name = name,
        description = description,
        avatar = avatar,
        subscriberCount = subscriberCount,
        isEncrypted = true,
    )

    @Test
    fun `channel preview escapes all user controlled fields and supports robots flag`() {
        val html = buildChannelPage(
            channel = channel(
                name = "<script>alert(1)</script>",
                description = "hi \"q\" & 'apos' <b>bold</b>",
                username = "safe_ch",
            ),
            baseUrl = "https://chat.example.com/",
            error = null,
            noIndex = true,
        )
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"), html)
        assertFalse(html.contains("<script>alert(1)</script>"), html)
        assertTrue(html.contains("&quot;q&quot;"), html)
        assertTrue(html.contains("&#39;apos&#39;"), html)
        assertTrue(html.contains("&lt;b&gt;bold&lt;/b&gt;"), html)
        assertTrue(html.contains("""content="noindex, nofollow""""), html)
        assertTrue(html.contains("https://chat.example.com/ch/safe_ch"), html)
        assertTrue(html.contains("maodouchat://ch/safe_ch"), html)
        assertTrue(html.contains("intent://ch/safe_ch#Intent;scheme=maodouchat;package=com.maodouchat;end"), html)
        assertTrue(html.contains("42 位订阅者"), html)
        assertFalse(html.contains("{{"), html)
    }

    @Test
    fun `channel preview rejects unsafe base urls and avatars`() {
        val badBase = buildChannelPage(channel(avatar = "//evil.example/x.png"), baseUrl = "javascript:alert(1)", error = null)
        assertFalse(badBase.contains("javascript:"), badBase)
        assertFalse(badBase.contains("evil.example"), badBase)
        assertTrue(badBase.contains("""content="index, follow""""), badBase)
        assertTrue(badBase.contains("no-avatar"), badBase)

        val relativeAvatar = buildChannelPage(channel(avatar = "avatar.png"), baseUrl = "https://chat.example.com", error = null)
        assertFalse(relativeAvatar.contains("avatar.png"), relativeAvatar)
        assertTrue(relativeAvatar.contains("summary\""), relativeAvatar)
        assertFalse(relativeAvatar.contains("summary_large_image"), relativeAvatar)

        val sameOrigin = buildChannelPage(channel(avatar = "/assets/logo.png"), baseUrl = "https://chat.example.com", error = null)
        assertTrue(sameOrigin.contains("https://chat.example.com/assets/logo.png"), sameOrigin)
        assertTrue(sameOrigin.contains("summary_large_image"), sameOrigin)
    }

    @Test
    fun `directory escapes query encodes links and applies pagination and robots`() {
        val page = PublicChannelDirectoryPage(
            channels = listOf(
                channel(
                    username = "alpha_ch",
                    name = "<b>Alpha</b>",
                    description = "a".repeat(220) + "<img src=x onerror=alert(1)>",
                    subscriberCount = 10,
                )
            ),
            total = 45,
            limit = 20,
            offset = 0,
            query = "\"<script>&",
            sort = ChannelDirectorySort.NAME,
        )
        val html = buildChannelDirectoryPage(
            page = page,
            baseUrl = "https://chat.example.com",
            query = page.query,
            sort = page.sort,
            currentPage = 1,
            error = null,
        )
        assertTrue(html.contains("state-list"), html)
        assertTrue(html.contains("""content="noindex, follow""""), html)
        assertTrue(html.contains("&lt;b&gt;Alpha&lt;/b&gt;"), html)
        assertFalse(html.contains("<img src=x onerror=alert(1)>"), html)
        assertTrue(html.contains("&quot;&lt;script&gt;&amp;"), html)
        assertFalse(html.contains("\"<script>&"), html)
        assertTrue(html.contains("第 1 / 3 页"), html)
        assertTrue(html.contains("下一页"), html)
        assertTrue(html.contains("sort=name"), html)
        assertTrue(html.contains("page=2"), html)
        assertFalse(html.contains("{{"), html)

        val emptyHtml = buildChannelDirectoryPage(
            page = page.copy(channels = emptyList(), total = 0, query = ""),
            baseUrl = "/",
            query = "",
            sort = ChannelDirectorySort.POPULAR,
            currentPage = 1,
            error = null,
        )
        assertTrue(emptyHtml.contains("state-empty"), emptyHtml)
        assertTrue(emptyHtml.contains("""content="index, follow""""), emptyHtml)
        assertTrue(emptyHtml.contains("暂无匹配的公开频道"), emptyHtml)
    }
}
