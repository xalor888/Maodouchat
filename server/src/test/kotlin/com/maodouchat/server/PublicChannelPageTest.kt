package com.maodouchat.server

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PublicChannelPageTest {

    @Test
    fun `channel html template has required tokens strict csp and no scripts`() {
        val html = requireNotNull(javaClass.classLoader.getResource("public/channel.html")) {
            "public/channel.html missing from classpath"
        }.readText()

        for (token in CHANNEL_REQUIRED_TOKENS) {
            assertTrue(html.contains("{{$token}}"), "channel.html must include {{$token}}")
        }
        assertTrue(html.contains("""rel="stylesheet" href="/assets/channel.css""""), html)
        assertTrue(html.contains("Content-Security-Policy"), html)
        assertTrue(html.contains("style-src 'self'"), html)
        assertTrue(html.contains("form-action 'none'"), html)
        assertFalse(html.contains("unsafe-inline"), html)
        assertFalse(html.contains("<script"), html)
        assertTrue(html.contains("og:title"), html)
        assertTrue(html.contains("twitter:card"), html)
        assertTrue(html.contains("不显示消息内容与成员名单"), html)
    }

    @Test
    fun `channels directory template supports get search strict csp and no scripts`() {
        val html = requireNotNull(javaClass.classLoader.getResource("public/channels.html")) {
            "public/channels.html missing from classpath"
        }.readText()

        for (token in DIRECTORY_REQUIRED_TOKENS) {
            assertTrue(html.contains("{{$token}}"), "channels.html must include {{$token}}")
        }
        assertTrue(html.contains("""rel="stylesheet" href="/assets/channel.css""""), html)
        assertTrue(html.contains("Content-Security-Policy"), html)
        assertTrue(html.contains("form-action 'self'"), html)
        assertTrue(html.contains("""method="get""""), html)
        assertFalse(html.contains("unsafe-inline"), html)
        assertFalse(html.contains("<script"), html)
        assertTrue(html.contains("不包含消息正文与成员名单"), html)
    }

    @Test
    fun `channel css supports dark mode reduced motion and directory grid`() {
        val css = requireNotNull(javaClass.classLoader.getResource("public/assets/channel.css")) {
            "public/assets/channel.css missing from classpath"
        }.readText()
        assertTrue(css.contains("prefers-color-scheme: dark"), css)
        assertTrue(css.contains("prefers-reduced-motion: reduce"), css)
        assertTrue(css.contains("backdrop-filter"), css)
        assertTrue(css.contains(".dir-grid"), css)
        assertTrue(css.contains(".state-channel"), css)
        assertTrue(css.contains(".state-list"), css)
        assertTrue(css.contains(".state-error"), css)
        assertTrue(css.contains(".state-empty"), css)
    }

    private companion object {
        val CHANNEL_REQUIRED_TOKENS = listOf(
            "TITLE",
            "DESCRIPTION",
            "ROBOTS",
            "CANONICAL",
            "OG_URL",
            "OG_IMAGE_TAGS",
            "TWITTER_CARD",
            "TWITTER_IMAGE_TAG",
            "BODY_CLASS",
            "BASE_HREF",
            "DIRECTORY_URL",
            "INITIAL",
            "AVATAR_IMG",
            "NAME",
            "USERNAME",
            "SUBSCRIBER_COUNT",
            "CHANNEL_DESCRIPTION",
            "DEEP_LINK",
            "INTENT_LINK",
            "ERROR_TITLE",
            "ERROR_DESC",
            "YEAR",
        )
        val DIRECTORY_REQUIRED_TOKENS = listOf(
            "TITLE",
            "DESCRIPTION",
            "ROBOTS",
            "CANONICAL",
            "BASE_HREF",
            "BODY_CLASS",
            "SEARCH_ACTION",
            "QUERY",
            "SORT_VALUE",
            "SORT_LINKS",
            "RESULT_SUMMARY",
            "CHANNEL_CARDS",
            "PAGINATION",
            "ERROR_TITLE",
            "ERROR_DESC",
            "YEAR",
        )
    }
}
