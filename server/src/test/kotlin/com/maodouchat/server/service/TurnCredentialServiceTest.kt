package com.maodouchat.server.service

import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TurnCredentialServiceTest {
    @Test
    fun `issues user scoped short lived coturn credential`() {
        val secret = "0123456789abcdef0123456789abcdef"
        val response = TurnCredentialService(
            turnUrls = listOf("turn:turn.example.com:3478", "turns:turn.example.com:5349"),
            sharedSecret = secret,
            ttlSeconds = 600,
            nowSeconds = { 1_000 }
        ).issue("user-a")

        assertTrue(response.turnEnabled)
        assertEquals(1_600_000, response.expiresAt)
        val turn = response.iceServers.single { it.username.isNotBlank() }
        assertEquals("1600:user-a", turn.username)
        assertEquals(expectedCredential(secret, turn.username), turn.credential)
        assertEquals(2, turn.urls.size)
    }

    @Test
    fun `falls back to stun when turn is not configured`() {
        val response = TurnCredentialService(emptyList(), "", nowSeconds = { 1_000 }).issue("user-a")

        assertFalse(response.turnEnabled)
        assertTrue(response.iceServers.isNotEmpty())
        assertTrue(response.iceServers.all { it.username.isBlank() && it.credential.isBlank() })
    }

    @Test
    fun `sanitizes userId in coturn username to prevent colon and newline injection`() {
        val secret = "0123456789abcdef0123456789abcdef"
        val response = TurnCredentialService(
            turnUrls = listOf("turn:turn.example.com:3478"),
            sharedSecret = secret,
            ttlSeconds = 600,
            nowSeconds = { 1_000 }
        ).issue("user:admin\r\nmalicious")

        val turn = response.iceServers.single { it.username.isNotBlank() }
        assertEquals("1600:user_adminmalicious", turn.username)
    }

    @Test
    fun `binds callId into username when provided`() {
        val secret = "0123456789abcdef0123456789abcdef"
        val response = TurnCredentialService(
            turnUrls = listOf("turn:turn.example.com:3478"),
            sharedSecret = secret,
            ttlSeconds = 600,
            nowSeconds = { 1_000 },
        ).issue("user-a", callId = "call-9")

        val turn = response.iceServers.single { it.username.isNotBlank() }
        assertEquals("1600:user-a:call-9", turn.username)
        assertEquals(expectedCredential(secret, turn.username), turn.credential)
    }

    @Test
    fun `revokeForCall disables further turn issuance for that session`() {
        val secret = "0123456789abcdef0123456789abcdef"
        val service = TurnCredentialService(
            turnUrls = listOf("turn:turn.example.com:3478"),
            sharedSecret = secret,
            ttlSeconds = 600,
            nowSeconds = { 1_000 },
        )
        service.revokeForCall("user-a", "call-9")
        val revoked = service.issue("user-a", callId = "call-9")
        assertFalse(revoked.turnEnabled)
        assertTrue(revoked.iceServers.all { it.username.isBlank() })

        val otherCall = service.issue("user-a", callId = "call-other")
        assertTrue(otherCall.turnEnabled)
        assertTrue(otherCall.iceServers.any { it.username.isNotBlank() })

        val noCallScope = service.issue("user-a")
        assertTrue(noCallScope.turnEnabled)
    }

    @Test
    fun `revoked call keys are bounded by LRU capacity`() {
        var now = 1_000L
        val secret = "0123456789abcdef0123456789abcdef"
        val service = TurnCredentialService(
            turnUrls = listOf("turn:turn.example.com:3478"),
            sharedSecret = secret,
            ttlSeconds = 600,
            nowSeconds = { now },
            revokedCacheCapacity = 2,
        )
        service.revokeForCall("user-a", "call-1")
        service.revokeForCall("user-a", "call-2")
        service.revokeForCall("user-a", "call-3")

        assertTrue(service.issue("user-a", "call-1").turnEnabled, "最旧撤销键应被容量淘汰")
        assertFalse(service.issue("user-a", "call-2").turnEnabled)
        assertFalse(service.issue("user-a", "call-3").turnEnabled)
    }

    @Test
    fun `revoked call key expires after turn ttl`() {
        var now = 1_000L
        val service = TurnCredentialService(
            turnUrls = listOf("turn:turn.example.com:3478"),
            sharedSecret = "0123456789abcdef0123456789abcdef",
            ttlSeconds = 600,
            nowSeconds = { now },
        )
        service.revokeForCall("user-a", "call-1")
        assertFalse(service.issue("user-a", "call-1").turnEnabled)
        now += 600L
        assertTrue(service.issue("user-a", "call-1").turnEnabled, "撤销键随 TURN 凭据 TTL 过期")
    }

    private fun expectedCredential(secret: String, username: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA1"))
        return Base64.getEncoder().encodeToString(mac.doFinal(username.toByteArray()))
    }
}
