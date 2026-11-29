package com.maodouchat.server.plugins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoutingAuthHelpersFuzzTest {
    @Test
    fun `proxy headers win only when trusted and well formed`() {
        assertEquals("1.2.3.4", resolveClientAddress(true, "1.2.3.4", null, "9.9.9.9"))
        assertEquals("1.2.3.4", resolveClientAddress(true, null, "10.0.0.1, 1.2.3.4", "9.9.9.9"))
        assertEquals("9.9.9.9", resolveClientAddress(false, "1.2.3.4", null, "9.9.9.9"))
        assertEquals("9.9.9.9", resolveClientAddress(true, "not an ip", null, "9.9.9.9"))
        assertEquals("2001:db8::1", resolveClientAddress(true, " 2001:db8::1 ", null, "9.9.9.9"))
        assertEquals("unknown", resolveClientAddress(true, null, null, null))
        assertEquals("unknown", resolveClientAddress(true, null, null, "   "))
        // An overlong proxy value falls through to the direct address.
        assertEquals("9.9.9.9", resolveClientAddress(true, "1".repeat(65), null, "9.9.9.9"))
    }

    @Test
    fun `bearer token parsing is strict about scheme and whitespace`() {
        assertEquals("abc123", "Bearer abc123".bearerTokenOrNull())
        assertEquals("xyz", "bearer   xyz  ".bearerTokenOrNull())
        assertEquals("t", "BEARER t".bearerTokenOrNull())
        assertNull("Basic abc".bearerTokenOrNull())
        assertNull("Bearer".bearerTokenOrNull())
        assertNull("Bearer ".bearerTokenOrNull())
        assertNull("Bearer a b".bearerTokenOrNull())
        assertNull("".bearerTokenOrNull())
        assertNull((null as String?).bearerTokenOrNull())
        // Tabs are not the scheme separator: no space, no token.
        assertNull(" Bearer\ta\tb ".bearerTokenOrNull())
    }

    @Test
    fun `email domain blocklist matches normalized domain`() {
        val blocklist = setOf("example.com", "spam.test")
        assertTrue(isRegistrationEmailDomainBlocked("A@Example.COM", blocklist))
        assertTrue(isRegistrationEmailDomainBlocked("  a@spam.test  ", blocklist))
        assertFalse(isRegistrationEmailDomainBlocked("a@ok.com", blocklist))
        assertFalse(isRegistrationEmailDomainBlocked("no-at-sign", blocklist))
        assertFalse(isRegistrationEmailDomainBlocked("@", blocklist))
        assertFalse(isRegistrationEmailDomainBlocked("a@", blocklist))
        // Only the part after the last '@' is the domain.
        assertFalse(isRegistrationEmailDomainBlocked("a@EXAMPLE.COM@ok.com", blocklist))
    }

    @Test
    fun `direct address falls back to unknown`() {
        assertEquals("unknown", resolveClientAddress(false, null, null, null))
        assertEquals("unknown", resolveClientAddress(false, null, null, ""))
        assertEquals("x".repeat(100), resolveClientAddress(false, null, null, "x".repeat(150)))
    }
}
