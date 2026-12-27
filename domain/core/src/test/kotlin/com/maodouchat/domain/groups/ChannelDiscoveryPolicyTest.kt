package com.maodouchat.domain.groups

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelDiscoveryPolicyTest {

    @Test
    fun `resolves explicit handles and deep links`() {
        val atHandle = ChannelDiscoveryPolicy.resolveLookup("  @Maodou_News  ")
        assertEquals(ResolvedChannelLookup("maodou_news", isExplicit = true), atHandle)

        val shortPath = ChannelDiscoveryPolicy.resolveLookup("ch/Dev_Updates/")
        assertEquals(ResolvedChannelLookup("dev_updates", isExplicit = true), shortPath)

        val leadingSlashPath = ChannelDiscoveryPolicy.resolveLookup("/ch/ops-log?ref=1#top")
        assertEquals(ResolvedChannelLookup("ops-log", isExplicit = true), leadingSlashPath)

        val customScheme = ChannelDiscoveryPolicy.resolveLookup("maodouchat://ch/Release_Notes")
        assertEquals(ResolvedChannelLookup("release_notes", isExplicit = true), customScheme)

        val canonicalHttps = ChannelDiscoveryPolicy.resolveLookup("https://chat.mdou.me/ch/news_01?embed=1#section")
        assertEquals(ResolvedChannelLookup("news_01", isExplicit = true), canonicalHttps)

        val trailingSlashHttps = ChannelDiscoveryPolicy.resolveLookup("https://chat.mdou.me/ch/news_01/")
        assertEquals(ResolvedChannelLookup("news_01", isExplicit = true), trailingSlashHttps)
    }

    @Test
    fun `resolves self hosted public channel links only for trusted base url`() {
        val trusted = "https://chat.example.org:8443"
        assertEquals(
            "team_news",
            ChannelDiscoveryPolicy.resolveExplicitLookupUsername(
                "https://chat.example.org:8443/ch/Team_News?embed=1#top",
                trustedBaseUrl = trusted,
            ),
        )
        assertNull(
            ChannelDiscoveryPolicy.resolveLookup(
                "https://evil.example.org/ch/team_news",
                trustedBaseUrl = trusted,
            ),
        )
        assertNull(
            ChannelDiscoveryPolicy.resolveLookup(
                "https://chat.example.org@evil.example.org/ch/team_news",
                trustedBaseUrl = trusted,
            ),
        )
    }

    @Test
    fun `distinguishes bare handles from explicit syntax`() {
        val bare = ChannelDiscoveryPolicy.resolveLookup("maodou_news")
        assertEquals(ResolvedChannelLookup("maodou_news", isExplicit = false), bare)
        assertEquals("maodou_news", ChannelDiscoveryPolicy.resolveLookupUsername("maodou_news"))
        assertNull(ChannelDiscoveryPolicy.resolveExplicitLookupUsername("maodou_news"))

        assertNull(
            ChannelDiscoveryPolicy.shouldShowSearchChannelShortcut("maodou_news", hasLocalMatches = true),
        )
        assertEquals(
            ResolvedChannelLookup("maodou_news", isExplicit = false),
            ChannelDiscoveryPolicy.shouldShowSearchChannelShortcut("maodou_news", hasLocalMatches = false),
        )
        assertEquals(
            ResolvedChannelLookup("maodou_news", isExplicit = true),
            ChannelDiscoveryPolicy.shouldShowSearchChannelShortcut("@maodou_news", hasLocalMatches = true),
        )
    }

    @Test
    fun `rejects invalid handles, extra path segments, and non channel links`() {
        val invalidInputs = listOf(
            "",
            "   ",
            "@",
            "ab",
            "@ab",
            "@@maodou_news",
            "bad!name",
            "with space",
            "a".repeat(51),
            "ch/news/extra",
            "maodouchat://ch/news/extra",
            "https://chat.mdou.me/ch/a%20b",
            "https://chat.mdou.me/u/alice",
            "https://chat.mdou.me/c/chat_1",
            "https://evil.com/ch/maodou_news",
            "ftp://chat.mdou.me/ch/maodou_news",
            "hello.world",
        )
        invalidInputs.forEach { input ->
            assertNull("Expected null for '$input'", ChannelDiscoveryPolicy.resolveLookup(input))
        }
    }

    @Test
    fun `pushRecentChannel normalizes deduplicates and caps history`() {
        val initial = listOf("@Alpha", "beta_1", "ab", "alpha", "gamma", "delta", "epsilon", "zeta", "eta")
        val normalized = ChannelDiscoveryPolicy.normalizeRecentList(initial)
        assertEquals(listOf("alpha", "beta_1", "gamma", "delta", "epsilon", "zeta"), normalized)
        assertTrue(normalized.size == ChannelDiscoveryPolicy.MAX_RECENT_CHANNELS)

        val pushed = ChannelDiscoveryPolicy.pushRecentChannel(normalized, "@Gamma")
        assertEquals(listOf("gamma", "alpha", "beta_1", "delta", "epsilon", "zeta"), pushed)

        val ignoredInvalid = ChannelDiscoveryPolicy.pushRecentChannel(pushed, "!!")
        assertEquals(pushed, ignoredInvalid)
        assertFalse("!!" in ignoredInvalid)
    }
}
