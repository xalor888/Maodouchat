package com.maodouchat.server.config

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiteEmbeddedH2ConfigTest {
    private val originalOptIn = System.getProperty("LITE_EMBEDDED_H2")

    @AfterTest
    fun restoreSystemProperties() {
        if (originalOptIn == null) {
            System.clearProperty("LITE_EMBEDDED_H2")
        } else {
            System.setProperty("LITE_EMBEDDED_H2", originalOptIn)
        }
    }

    @Test
    fun `liteEmbeddedH2 defaults to false and parses strict boolean`() {
        System.clearProperty("LITE_EMBEDDED_H2")
        assertFalse(ServerConfig.liteEmbeddedH2)

        System.setProperty("LITE_EMBEDDED_H2", "true")
        assertTrue(ServerConfig.liteEmbeddedH2)

        System.setProperty("LITE_EMBEDDED_H2", "false")
        assertFalse(ServerConfig.liteEmbeddedH2)

        System.setProperty("LITE_EMBEDDED_H2", "yes")
        assertFalse(ServerConfig.liteEmbeddedH2)
    }

    @Test
    fun `full profile rejects file-based H2 even when opt-in is true`() {
        val url = "jdbc:h2:file:/data/maodouchat;MODE=PostgreSQL"
        val err1 = assertFailsWith<IllegalArgumentException> {
            validateProductionDatabase(serverProfile = "full", liteEmbeddedH2 = false, databaseUrl = url)
        }
        assertEquals("Production DATABASE_URL should use PostgreSQL, not file-based H2.", err1.message)

        val err2 = assertFailsWith<IllegalArgumentException> {
            validateProductionDatabase(serverProfile = "full", liteEmbeddedH2 = true, databaseUrl = url)
        }
        assertEquals("Production DATABASE_URL should use PostgreSQL, not file-based H2.", err2.message)
    }

    @Test
    fun `lite profile rejects file-based H2 when opt-in is false`() {
        val url = "jdbc:h2:file:/data/maodouchat;MODE=PostgreSQL"
        val err = assertFailsWith<IllegalArgumentException> {
            validateProductionDatabase(serverProfile = "lite", liteEmbeddedH2 = false, databaseUrl = url)
        }
        assertEquals("Production DATABASE_URL should use PostgreSQL, not file-based H2.", err.message)
    }

    @Test
    fun `lite profile allows file-based H2 only when opt-in is true`() {
        assertTrue(
            validateProductionDatabase(
                serverProfile = "lite",
                liteEmbeddedH2 = true,
                databaseUrl = "jdbc:h2:file:/data/maodouchat;MODE=PostgreSQL",
            )
        )
        assertTrue(
            validateProductionDatabase(
                serverProfile = " LITE ",
                liteEmbeddedH2 = true,
                databaseUrl = "  JDBC:H2:FILE:/data/maodouchat;MODE=PostgreSQL",
            )
        )
    }

    @Test
    fun `unknown profile rejects file-based H2 even when opt-in is true`() {
        assertFailsWith<IllegalArgumentException> {
            validateProductionDatabase(
                serverProfile = "lite-ish",
                liteEmbeddedH2 = true,
                databaseUrl = "jdbc:h2:file:/data/maodouchat;MODE=PostgreSQL",
            )
        }
    }

    @Test
    fun `in-memory H2 is rejected for every profile and opt-in combination`() {
        val urls = listOf(
            "jdbc:h2:mem:maodouchat;DB_CLOSE_DELAY=-1",
            "JDBC:H2:MEM:test",
        )
        for (url in urls) {
            for (profile in listOf("full", "lite")) {
                for (optIn in listOf(false, true)) {
                    val err = assertFailsWith<IllegalArgumentException>(
                        "Expected rejection for profile=$profile optIn=$optIn url=$url"
                    ) {
                        validateProductionDatabase(serverProfile = profile, liteEmbeddedH2 = optIn, databaseUrl = url)
                    }
                    assertEquals(
                        "Production DATABASE_URL must be persistent; in-memory H2 is not allowed.",
                        err.message,
                    )
                }
            }
        }
    }

    @Test
    fun `postgresql url is allowed for every profile and opt-in combination`() {
        val url = "jdbc:postgresql://db:5432/maodouchat"
        for (profile in listOf("full", "lite")) {
            for (optIn in listOf(false, true)) {
                assertFalse(
                    validateProductionDatabase(serverProfile = profile, liteEmbeddedH2 = optIn, databaseUrl = url),
                    "Expected postgresql to pass without embedded-H2 warning for profile=$profile optIn=$optIn",
                )
            }
        }
    }
}
