package com.maodouchat.core.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OidcModelsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun oidcStatusDtoDefaultsAndRoundTrips() {
        val empty = json.decodeFromString<OidcStatusDto>("{}")
        assertFalse(empty.enabled)
        assertFalse(empty.registrationAllowed)

        val decoded = json.decodeFromString<OidcStatusDto>(
            """{"enabled":true,"registrationAllowed":false,"extra":"ignored"}"""
        )
        assertTrue(decoded.enabled)
        assertFalse(decoded.registrationAllowed)
        assertEquals(decoded, json.decodeFromString<OidcStatusDto>(json.encodeToString(decoded)))
    }

    @Test
    fun oidcStartRequestSerializesRedirectTo() {
        val req = OidcStartRequest(redirectTo = AppLinkRouter.OIDC_CALLBACK_REDIRECT)
        val encoded = json.encodeToString(req)
        assertEquals("""{"redirectTo":"maodouchat://oidc"}""", encoded)
        assertEquals(req, json.decodeFromString<OidcStartRequest>(encoded))
    }

    @Test
    fun oidcStartResponseDefaultsAndRoundTrips() {
        val empty = json.decodeFromString<OidcStartResponse>("{}")
        assertFalse(empty.ok)
        assertEquals("", empty.authorizationUrl)
        assertEquals(0, empty.expiresInSeconds)

        val resp = OidcStartResponse(
            ok = true,
            authorizationUrl = "https://idp.example.com/authorize?state=xyz",
            expiresInSeconds = 300,
        )
        assertEquals(resp, json.decodeFromString<OidcStartResponse>(json.encodeToString(resp)))
        val withUnknown = json.decodeFromString<OidcStartResponse>(
            """{"ok":true,"authorizationUrl":"https://idp.example.com/auth","expiresInSeconds":600,"future":1}"""
        )
        assertTrue(withUnknown.ok)
        assertEquals(600, withUnknown.expiresInSeconds)
    }

    @Test
    fun oidcExchangeRequestSerializesCode() {
        val req = OidcExchangeRequest(code = "one-time-code_123")
        val encoded = json.encodeToString(req)
        assertEquals("""{"code":"one-time-code_123"}""", encoded)
        assertEquals(req, json.decodeFromString<OidcExchangeRequest>(encoded))
    }

    @Test
    fun oidcUnlinkRequestSerializesOptionalProvider() {
        val defaultReq = OidcUnlinkRequest()
        assertEquals("{}", json.encodeToString(defaultReq))
        assertEquals(defaultReq, json.decodeFromString<OidcUnlinkRequest>("{}"))

        val explicitReq = OidcUnlinkRequest(provider = "oidc")
        val encoded = json.encodeToString(explicitReq)
        assertEquals("""{"provider":"oidc"}""", encoded)
        assertEquals(explicitReq, json.decodeFromString<OidcUnlinkRequest>(encoded))
    }

    @Test
    fun oidcUnlinkResponseDefaultsAndRoundTrips() {
        val empty = json.decodeFromString<OidcUnlinkResponse>("{}")
        assertFalse(empty.ok)
        assertFalse(empty.unlinked)

        val unlinked = json.decodeFromString<OidcUnlinkResponse>(
            """{"ok":true,"unlinked":true,"extra":"ignored"}"""
        )
        assertTrue(unlinked.ok)
        assertTrue(unlinked.unlinked)
        assertEquals(unlinked, json.decodeFromString<OidcUnlinkResponse>(json.encodeToString(unlinked)))

        val notLinked = json.decodeFromString<OidcUnlinkResponse>("""{"ok":true,"unlinked":false}""")
        assertTrue(notLinked.ok)
        assertFalse(notLinked.unlinked)
    }
}
