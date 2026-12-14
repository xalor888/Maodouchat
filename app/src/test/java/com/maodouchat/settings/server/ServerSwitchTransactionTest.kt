package com.maodouchat.settings.server

import com.maodouchat.core.model.ServerChangeResult
import com.maodouchat.core.session.ServerSwitchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServerSwitchTransactionTest {

    private val originalCredentials = ServerSwitchCredentials(
        accessToken = "old-access",
        refreshToken = "old-refresh",
        userId = "old-user",
        accessTokenExpiresAt = 111L,
        refreshTokenExpiresAt = 222L,
    )

    private class FakeCredentialStore(
        var current: ServerSwitchCredentials,
        private val restoreResult: Boolean = true,
    ) : ServerSwitchCredentialStore {
        var restoreCalls = 0
        override fun snapshot(): ServerSwitchCredentials = current
        override fun restore(credentials: ServerSwitchCredentials): Boolean {
            restoreCalls += 1
            current = credentials
            return restoreResult
        }
    }

    private fun transaction(
        store: FakeCredentialStore,
        switchServer: suspend (String) -> ServerChangeResult,
    ) = ServerSwitchTransaction(
        credentialStore = store,
        switchServer = switchServer,
        currentBaseUrl = { "https://old.test" },
    )

    @Test
    fun `validateServerUrl rejects empty and whitespace URLs`() {
        assertNotNull(ServerSwitchTransaction.validateServerUrl(""))
        assertNotNull(ServerSwitchTransaction.validateServerUrl("   "))
    }

    @Test
    fun `validateServerUrl rejects non-http protocols`() {
        val ftpResult = ServerSwitchTransaction.validateServerUrl("ftp://chat.example.com")
        assertNotNull(ftpResult)
        assertEquals("Only http:// or https:// addresses are supported", ftpResult)

        val wsResult = ServerSwitchTransaction.validateServerUrl("ws://chat.example.com")
        assertNotNull(wsResult)
        assertEquals("Only http:// or https:// addresses are supported", wsResult)
    }

    @Test
    fun `validateServerUrl accepts valid http and https URLs`() {
        assertNull(ServerSwitchTransaction.validateServerUrl("https://api.example.com"))
        assertNull(ServerSwitchTransaction.validateServerUrl("http://192.168.1.100:8080"))
        assertNull(ServerSwitchTransaction.validateServerUrl("http://localhost:3000"))
    }

    @Test
    fun `normalizeUrl trims whitespace and trailing slashes`() {
        assertEquals("https://api.example.com", ServerSwitchTransaction.normalizeUrl("  https://api.example.com/  "))
        assertEquals("http://10.0.0.2:8000", ServerSwitchTransaction.normalizeUrl("http://10.0.0.2:8000/"))
    }

    @Test
    fun `failed switch restores access refresh expiry and user id`() = runTest {
        val store = FakeCredentialStore(originalCredentials)
        val result = transaction(store) { ServerChangeResult.Failed("boom") }
            .executeSwitch("https://new.test")

        assertTrue(result is ServerSwitchResult.Failure)
        val failure = result as ServerSwitchResult.Failure
        assertEquals("boom", failure.reason)
        assertTrue(failure.rolledBack)
        assertEquals(originalCredentials, store.current)
        assertEquals("old-refresh", store.current.refreshToken)
        assertEquals(111L, store.current.accessTokenExpiresAt)
        assertEquals(222L, store.current.refreshTokenExpiresAt)
    }

    @Test
    fun `old credentials stay available while the switch runs`() = runTest {
        val store = FakeCredentialStore(originalCredentials)
        var tokenSeenBySwitch: String? = null

        transaction(store) {
            tokenSeenBySwitch = store.current.accessToken
            ServerChangeResult.Failed("boom")
        }.executeSwitch("https://new.test")

        assertEquals("old-access", tokenSeenBySwitch)
    }

    @Test
    fun `switch cancellation propagates without rollback`() = runTest {
        val store = FakeCredentialStore(originalCredentials)
        try {
            transaction(store) { throw CancellationException("scope gone") }
                .executeSwitch("https://new.test")
            fail("expected CancellationException")
        } catch (expected: CancellationException) {
            assertEquals("scope gone", expected.message)
        }
        assertEquals(0, store.restoreCalls)
    }

    @Test
    fun `successful switch does not restore the old credentials`() = runTest {
        val store = FakeCredentialStore(originalCredentials)
        val result = transaction(store) { ServerChangeResult.Changed }
            .executeSwitch("https://new.test")

        assertEquals(ServerSwitchResult.Success("https://old.test", "https://new.test"), result)
        assertEquals(0, store.restoreCalls)
    }

    @Test
    fun `failed rollback reports rolledBack false`() = runTest {
        val store = FakeCredentialStore(originalCredentials, restoreResult = false)
        val result = transaction(store) { ServerChangeResult.Failed("boom") }
            .executeSwitch("https://new.test")

        val failure = result as ServerSwitchResult.Failure
        assertFalse(failure.rolledBack)
    }
}
