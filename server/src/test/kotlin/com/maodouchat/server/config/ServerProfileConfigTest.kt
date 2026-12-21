package com.maodouchat.server.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServerProfileConfigTest {
    private fun withProfile(value: String?, block: () -> Unit) {
        val previous = System.getProperty("SERVER_PROFILE")
        try {
            if (value == null) System.clearProperty("SERVER_PROFILE") else System.setProperty("SERVER_PROFILE", value)
            block()
        } finally {
            if (previous == null) System.clearProperty("SERVER_PROFILE") else System.setProperty("SERVER_PROFILE", previous)
        }
    }

    @Test
    fun `profile defaults to full and accepts lite`() {
        withProfile(null) {
            assertEquals("full", ServerConfig.serverProfile)
            assertTrue(ServerConfig.isFullProfile)
        }
        withProfile(" LITE ") {
            assertEquals("lite", ServerConfig.serverProfile)
            assertFalse(ServerConfig.isFullProfile)
        }
    }

    @Test
    fun `unknown profile fails validation closed`() {
        withProfile("lite-ish") {
            assertFailsWith<IllegalArgumentException> { ServerConfig.validate() }
        }
    }
}
