package com.maodouchat.network.api

import com.maodouchat.core.model.ChannelPublisherSettingsDto
import com.maodouchat.core.model.UpdateChannelPublisherSettingsRequest
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelPublisherSettingsApiClientTest {

    @Test
    fun `getSettings builds encoded GET request and parses dto`() = runTest {
        var captured: Request? = null
        val client = HttpChannelPublisherSettingsApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { req ->
                captured = req
                Result.success("""{"channelId":"ch/1","signMessages":true,"includeCustomTitle":false,"version":3,"updatedAt":99}""")
            },
        )

        val result = client.getSettings("tok-1", "ch/1").getOrThrow()
        val request = captured ?: error("request not captured")
        assertEquals("GET", request.method)
        assertEquals("Bearer tok-1", request.header("Authorization"))
        assertEquals("https://api.example.com/api/channels/ch%2F1/publisher-settings", request.url.toString())
        assertEquals(
            ChannelPublisherSettingsDto(
                channelId = "ch/1",
                signMessages = true,
                includeCustomTitle = false,
                version = 3L,
                updatedAt = 99L,
            ),
            result,
        )
    }

    @Test
    fun `updateSettings sends JSON PUT body and rejects negative versions`() = runTest {
        var capturedBody = ""
        val client = HttpChannelPublisherSettingsApiClient(
            baseUrl = { "https://api.example.com" },
            execute = { req ->
                assertEquals("PUT", req.method)
                val buffer = Buffer()
                req.body!!.writeTo(buffer)
                capturedBody = buffer.readUtf8()
                Result.success("""{"channelId":"ch_1","signMessages":true,"includeCustomTitle":true,"version":2,"updatedAt":200}""")
            },
        )

        val updated = client.updateSettings(
            token = "tok-2",
            channelId = "ch_1",
            request = UpdateChannelPublisherSettingsRequest(
                signMessages = true,
                includeCustomTitle = true,
                expectedVersion = 1L,
            ),
        ).getOrThrow()

        assertTrue(capturedBody.contains("\"expectedVersion\":1"))
        assertEquals(2L, updated.version)
        assertNull(parseChannelPublisherSettings("""{"channelId":"ch_1","version":-1}""", "ch_1"))
        assertTrue(client.getSettings("tok-2", "   ").isFailure)
    }
}
