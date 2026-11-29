package com.maodouchat.server.plugins

import com.maodouchat.server.model.UserResponse
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 公开资料页 HTML 渲染：用户字段转义、错误文案映射、baseUrl 归一化（纯函数簇）。
// 断言只用模板无关的不变量之外的、真实模板也保证的渲染事实：本地校验把
// server/src/main/resources 放进 classpath，与 CI（Gradle）一致加载真实模板。
class PublicProfileHtmlFuzzTest {

    private fun user(
        name: String = "Alice",
        status: String = "hello",
        username: String? = "alice",
        avatar: String? = null,
    ) = UserResponse(
        id = "u1", name = name, email = "a@b.c", avatar = avatar,
        status = status, username = username,
    )

    @Test
    fun `user fields are escaped`() {
        val html = buildProfilePage(
            user(
                name = "<script>alert(1)</script>",
                status = "hi \"q\" & 'apos' <b>",
                username = "alice&bob",
                avatar = "https://cdn.example.com/a.png",
            ),
            baseUrl = "https://x.example.com",
            error = null,
        )
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"), html)
        assertFalse(html.contains("<script>alert(1)</script>"), html)
        assertTrue(html.contains("alice&amp;bob"), html)
        assertFalse(html.contains("alice&bob"), html)
        assertTrue(html.contains("&quot;q&quot;"), html)
        assertTrue(html.contains("&#39;apos&#39;"), html)
        assertTrue(html.contains("&lt;b&gt;"), html)
        assertTrue(html.contains("https://cdn.example.com/a.png"), html)
        assertTrue(html.contains("state-profile"), html)
    }

    @Test
    fun `error descriptions are mapped and escaped`() {
        val mapped = mapOf(
            "用户不存在" to "该用户不存在，或这张分享名片已经失效。",
            "用户名无效" to "这个分享链接的用户名格式不正确。",
            "请求过于频繁，请稍后再试" to "访问过于频繁，请稍后再打开这张名片。",
            "something else" to "暂时无法打开这张公开名片。",
        )
        for ((error, desc) in mapped) {
            val html = buildProfilePage(null, baseUrl = null, error = error)
            assertTrue(html.contains(desc), "$error -> $html")
            assertTrue(html.contains("state-error"), html)
        }
        val html = buildProfilePage(null, baseUrl = null, error = "<b>oops</b>")
        assertTrue(html.contains("&lt;b&gt;oops&lt;/b&gt;"), html)
        assertFalse(html.contains("<b>oops</b>"), html)
        assertTrue(html.contains("暂时无法打开这张公开名片。"), html)
    }

    @Test
    fun `base url resolution`() {
        val withBase = buildProfilePage(user(), baseUrl = "https://x.example.com/", error = null)
        assertTrue(withBase.contains("https://x.example.com/u/alice"), withBase)
        val rootBase = buildProfilePage(user(), baseUrl = "/", error = null)
        assertTrue(rootBase.contains("/u/alice"), rootBase)
        val padded = buildProfilePage(user(), baseUrl = "  https://x.example.com//  ", error = null)
        assertTrue(padded.contains("https://x.example.com/u/alice"), padded)
        val badBase = buildProfilePage(null, baseUrl = "javascript:alert(1)", error = "用户不存在")
        assertFalse(badBase.contains("javascript:"), badBase)
        assertTrue(badBase.contains("该用户不存在，或这张分享名片已经失效。"), badBase)
    }

    @Test
    fun `avatar links and deep links`() {
        val withAvatar = buildProfilePage(
            user(avatar = "https://cdn.example.com/a.png"),
            baseUrl = "https://x.example.com", error = null,
        )
        assertTrue(withAvatar.contains("https://cdn.example.com/a.png"), withAvatar)
        assertTrue(withAvatar.contains("summary_large_image"), withAvatar)
        assertTrue(withAvatar.contains("maodouchat://u/alice"), withAvatar)
        assertTrue(
            withAvatar.contains("intent://u/alice#Intent;scheme=maodouchat;package=com.maodouchat;end"),
            withAvatar,
        )
        val sameOrigin = buildProfilePage(
            user(avatar = "/a.png"),
            baseUrl = "https://x.example.com", error = null,
        )
        assertTrue(sameOrigin.contains("https://x.example.com/a.png"), sameOrigin)
        val relative = buildProfilePage(user(avatar = "avatar.png"), baseUrl = null, error = null)
        assertFalse(relative.contains("avatar.png"), relative)
        assertTrue(relative.contains("summary\""), relative)
        assertFalse(relative.contains("summary_large_image"), relative)
        val protocolRelative = buildProfilePage(
            user(avatar = "//evil.com/a.png"),
            baseUrl = "https://x.example.com", error = null,
        )
        assertFalse(protocolRelative.contains("evil.com"), protocolRelative)
    }
}
