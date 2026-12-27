package com.maodouchat.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class AppLinkSchemeParsingTest {

    @Test
    fun `maodou scheme parses single segment destinations and rejects extra segments`() {
        assertEquals(
            AppLinkParseResult.Accepted(AppLinkDestination.PublicProfile("alice.dev")),
            AppLinkRouter.parseMaodouScheme("u/alice.dev"),
        )
        assertEquals(
            AppLinkParseResult.Accepted(AppLinkDestination.PublicChannel("news_ch")),
            AppLinkRouter.parseMaodouScheme("ch/news_ch"),
        )
        assertEquals(
            AppLinkParseResult.Accepted(AppLinkDestination.GroupInvite("abc-123_XYZ")),
            AppLinkRouter.parseMaodouScheme("invite/abc-123_XYZ"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_username"),
            AppLinkRouter.parseMaodouScheme("u/alice/extra"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_channel"),
            AppLinkRouter.parseMaodouScheme("ch/news/extra"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_invite"),
            AppLinkRouter.parseMaodouScheme("invite/abc/extra"),
        )
    }

    @Test
    fun `maodou scheme parses chat and post queries`() {
        assertEquals(
            AppLinkParseResult.Accepted(AppLinkDestination.ChatDetail("chat-1", "msg-2")),
            AppLinkRouter.parseMaodouScheme("chat/chat-1?messageId=msg-2"),
        )
        assertEquals(
            AppLinkParseResult.Accepted(AppLinkDestination.PostDetail("post-1", "cmt-9")),
            AppLinkRouter.parseMaodouScheme("post/post-1?comment=cmt-9"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_chat"),
            AppLinkRouter.parseMaodouScheme("chat/chat-1/extra"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_post"),
            AppLinkRouter.parseMaodouScheme("post/post-1/extra"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_message"),
            AppLinkRouter.parseMaodouScheme("chat/chat-1?messageId=%20"),
        )
    }

    @Test
    fun `maodou oidc strictly requires a single oidc_code query parameter`() {
        val accepted = AppLinkRouter.parseMaodouScheme("oidc?oidc_code=valid_code-123")
        assertIs<AppLinkParseResult.Accepted>(accepted)
        assertEquals(AppLinkDestination.OidcCallback("valid_code-123"), accepted.destination)

        assertEquals(
            AppLinkParseResult.Rejected("bad_oidc"),
            AppLinkRouter.parseMaodouScheme("oidc?oidc_code=abc&extra=1"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_oidc"),
            AppLinkRouter.parseMaodouScheme("oidc?oidc_code=abc#frag"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_oidc"),
            AppLinkRouter.parseMaodouScheme("oidc/sub?oidc_code=abc"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_oidc_code"),
            AppLinkRouter.parseMaodouScheme("oidc?oidc_code=bad!code"),
        )
    }

    @Test
    fun `https chat mdou parses supported routes and rejects extras or unknown paths`() {
        assertEquals(
            AppLinkParseResult.Accepted(AppLinkDestination.PublicProfile("bob")),
            AppLinkRouter.parseHttpsChatMdou("/u/bob"),
        )
        assertEquals(
            AppLinkParseResult.Accepted(AppLinkDestination.PublicChannel("updates")),
            AppLinkRouter.parseHttpsChatMdou("/ch/updates"),
        )
        assertEquals(
            AppLinkParseResult.Accepted(AppLinkDestination.ChatDetail("c_42")),
            AppLinkRouter.parseHttpsChatMdou("/c/c_42"),
        )
        assertEquals(
            AppLinkParseResult.Accepted(AppLinkDestination.GroupInvite("INV_9")),
            AppLinkRouter.parseHttpsChatMdou("/join/INV_9"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("empty_path"),
            AppLinkRouter.parseHttpsChatMdou("/"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("unsupported"),
            AppLinkRouter.parseHttpsChatMdou("/unknown/abc"),
        )
        assertEquals(
            AppLinkParseResult.Rejected("bad_chat"),
            AppLinkRouter.parseHttpsChatMdou("/c/c_42/more"),
        )
    }

    @Test
    fun `parseQueryParam decodes matching key and skips malformed entries`() {
        assertEquals("hello world", AppLinkRouter.parseQueryParam("foo=bar&msg=hello%20world", "msg"))
        assertNull(AppLinkRouter.parseQueryParam("", "msg"))
        assertNull(AppLinkRouter.parseQueryParam("=empty&msg=", "msg"))
        assertNull(AppLinkRouter.parseQueryParam("other=1", "msg"))
    }
}
