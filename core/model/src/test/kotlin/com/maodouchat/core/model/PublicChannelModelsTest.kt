package com.maodouchat.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicChannelModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `deserializes public channel response matching server shape`() {
        val raw = """
            {
              "ok": true,
              "channel": {
                "id": "ch_1",
                "username": "maodou_news",
                "name": "Maodou News",
                "description": "Official updates",
                "avatar": "https://cdn.example.com/ch.png",
                "subscriberCount": 42,
                "isEncrypted": true
              }
            }
        """.trimIndent()

        val response = json.decodeFromString(PublicChannelResponse.serializer(), raw)
        assertTrue(response.ok)
        val preview = PublicChannelPolicy.toPreviewData(response, fallbackUsername = "fallback")
        assertNotNull(preview)
        assertEquals("ch_1", preview!!.id)
        assertEquals("maodou_news", preview.username)
        assertEquals("Maodou News", preview.name)
        assertEquals("Official updates", preview.description)
        assertEquals("https://cdn.example.com/ch.png", preview.avatar)
        assertEquals(42, preview.subscriberCount)
        assertTrue(preview.isEncrypted)
    }

    @Test
    fun `toPreviewData rejects failed or empty channel and normalizes blanks`() {
        assertNull(PublicChannelPolicy.toPreviewData(PublicChannelResponse(ok = false, channel = null), "news"))
        assertNull(
            PublicChannelPolicy.toPreviewData(
                PublicChannelResponse(ok = true, channel = PublicChannelDto(id = "", name = "Empty")),
                "news",
            ),
        )
        val preview = PublicChannelPolicy.toPreviewData(
            PublicChannelResponse(
                ok = true,
                channel = PublicChannelDto(
                    id = "ch_2",
                    username = null,
                    name = "Fallback",
                    description = "   ",
                    avatar = "",
                    subscriberCount = -3,
                    isEncrypted = false,
                ),
            ),
            fallbackUsername = "fallback_ch",
        )
        assertNotNull(preview)
        assertEquals("fallback_ch", preview!!.username)
        assertNull(preview.description)
        assertNull(preview.avatar)
        assertEquals(0, preview.subscriberCount)
        assertFalse(preview.isEncrypted)
    }

    @Test
    fun `username normalization and validation match server rules`() {
        assertEquals("maodou_news", PublicChannelPolicy.normalizeUsername("@Maodou_News"))
        assertTrue(PublicChannelPolicy.isValidUsername("maodou_news"))
        assertTrue(PublicChannelPolicy.isValidUsername("a-b_1"))
        assertFalse(PublicChannelPolicy.isValidUsername("ab"))
        assertFalse(PublicChannelPolicy.isValidUsername("bad!name"))
        assertFalse(PublicChannelPolicy.isValidUsername("a".repeat(51)))
    }

    @Test
    fun `classifyJoinError maps server codes and http statuses`() {
        assertEquals(
            PublicChannelJoinErrorKind.CHANNELS_DISABLED,
            PublicChannelPolicy.classifyJoinError(
                ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "CHANNELS_DISABLED"),
            ),
        )
        assertEquals(
            PublicChannelJoinErrorKind.BLOCKED,
            PublicChannelPolicy.classifyJoinError(
                ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "CHANNEL_JOIN_BLOCKED"),
            ),
        )
        assertEquals(
            PublicChannelJoinErrorKind.MEMBER_LIMIT_EXCEEDED,
            PublicChannelPolicy.classifyJoinError(
                ApiException(ApiFailureKind.HTTP, statusCode = 409, serverCode = "CHANNEL_MEMBER_LIMIT_EXCEEDED"),
            ),
        )
        assertEquals(
            PublicChannelJoinErrorKind.UNAUTHORIZED,
            PublicChannelPolicy.classifyJoinError(ApiException(ApiFailureKind.HTTP, statusCode = 401)),
        )
        assertEquals(
            PublicChannelJoinErrorKind.NOT_FOUND,
            PublicChannelPolicy.classifyJoinError(ApiException(ApiFailureKind.HTTP, statusCode = 404)),
        )
        assertEquals(
            PublicChannelJoinErrorKind.RATE_LIMITED,
            PublicChannelPolicy.classifyJoinError(ApiException(ApiFailureKind.HTTP, statusCode = 429)),
        )
        assertEquals(
            PublicChannelJoinErrorKind.NETWORK,
            PublicChannelPolicy.classifyJoinError(ApiException(ApiFailureKind.NETWORK)),
        )
        assertEquals(
            PublicChannelJoinErrorKind.UNKNOWN,
            PublicChannelPolicy.classifyJoinError(IllegalStateException("boom")),
        )
    }
}
