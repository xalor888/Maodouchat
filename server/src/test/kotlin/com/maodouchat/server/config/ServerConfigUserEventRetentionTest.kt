package com.maodouchat.server.config

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ServerConfigUserEventRetentionTest {
    private val trackedProps = listOf(
        "USER_EVENT_RETENTION_DAYS",
        "JWT_SECRET",
        "STORAGE_DIR",
    )

    private val originalValues = trackedProps.associateWith { System.getProperty(it) }
    private var tempStorageDir: java.io.File? = null

    @AfterTest
    fun restoreSystemProperties() {
        originalValues.forEach { (key, value) ->
            if (value == null) System.clearProperty(key) else System.setProperty(key, value)
        }
        tempStorageDir?.deleteRecursively()
        tempStorageDir = null
    }

    private fun prepareBaseServerConfig() {
        System.setProperty("JWT_SECRET", "0123456789abcdef0123456789abcdef")
        val dir = Files.createTempDirectory("user-event-retention-config-test").toFile()
        tempStorageDir = dir
        System.setProperty("STORAGE_DIR", dir.absolutePath)
    }

    @Test
    fun `defaults to 30 days`() {
        System.clearProperty("USER_EVENT_RETENTION_DAYS")
        assertEquals(ServerConfig.DEFAULT_USER_EVENT_RETENTION_DAYS, ServerConfig.userEventRetentionDays)
        assertEquals(30, ServerConfig.userEventRetentionDays)
    }

    @Test
    fun `accepts valid retention days within bounds`() {
        System.setProperty("USER_EVENT_RETENTION_DAYS", "1")
        assertEquals(1, ServerConfig.userEventRetentionDays)

        System.setProperty("USER_EVENT_RETENTION_DAYS", "90")
        assertEquals(90, ServerConfig.userEventRetentionDays)

        System.setProperty("USER_EVENT_RETENTION_DAYS", "365")
        assertEquals(365, ServerConfig.userEventRetentionDays)
    }

    @Test
    fun `clamps out of range values and falls back to default for non-numeric input`() {
        prepareBaseServerConfig()

        System.setProperty("USER_EVENT_RETENTION_DAYS", "0")
        assertEquals(ServerConfig.MIN_USER_EVENT_RETENTION_DAYS, ServerConfig.userEventRetentionDays)
        ServerConfig.validate()

        System.setProperty("USER_EVENT_RETENTION_DAYS", "-15")
        assertEquals(ServerConfig.MIN_USER_EVENT_RETENTION_DAYS, ServerConfig.userEventRetentionDays)
        ServerConfig.validate()

        System.setProperty("USER_EVENT_RETENTION_DAYS", "999")
        assertEquals(ServerConfig.MAX_USER_EVENT_RETENTION_DAYS, ServerConfig.userEventRetentionDays)
        ServerConfig.validate()

        System.setProperty("USER_EVENT_RETENTION_DAYS", "not-a-number")
        assertEquals(ServerConfig.DEFAULT_USER_EVENT_RETENTION_DAYS, ServerConfig.userEventRetentionDays)
        ServerConfig.validate()
    }
}
