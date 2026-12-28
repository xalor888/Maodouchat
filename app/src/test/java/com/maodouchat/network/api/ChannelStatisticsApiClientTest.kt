package com.maodouchat.network.api

import com.maodouchat.core.model.ChannelStatisticsRemoteDto
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelStatisticsApiClientTest {

    @Test
    fun `getStatistics builds encoded request and parses aggregate`() = runTest {
        var captured: Request? = null
        val client = HttpChannelStatisticsApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { request ->
                captured = request
                Result.success(
                    """{"channelId":"ch/1","totalPosts":5,"postsLast7Days":2,"totalViews":40,"viewCountsByMessageId":{"m1":12},"commentCountsByMessageId":{"m1":3},"extra":"ignored"}""",
                )
            },
        )

        val result = client.getStatistics("tok-1", "ch/1").getOrThrow()
        val request = captured ?: error("request not captured")
        assertEquals("GET", request.method)
        assertEquals("Bearer tok-1", request.header("Authorization"))
        assertEquals("https://api.example.com/api/channels/ch%2F1/statistics", request.url.toString())
        assertEquals("ch/1", result.channelId)
        assertEquals(5, result.totalPosts)
        assertEquals(40L, result.totalViews)
        assertEquals(mapOf("m1" to 12L), result.viewCountsByMessageId)
        assertEquals(mapOf("m1" to 3), result.commentCountsByMessageId)
    }

    @Test
    fun `parse clamps negative aggregate fields and rejects blank channel ids`() = runTest {
        val parsed = parseChannelStatistics(
            """{"channelId":"","totalPosts":-2,"postsLast7Days":-1,"totalViews":-5,"averageViewsPerPost":-3,"maxViews":-4,"viewCountsByMessageId":{"m1":-8,"":2},"commentCountsByMessageId":{"m1":-2}}""",
            fallbackChannelId = "ch_1",
        )
        assertNotNull(parsed)
        assertEquals("ch_1", parsed!!.channelId)
        assertEquals(0, parsed.totalPosts)
        assertEquals(0L, parsed.totalViews)
        assertNull(parsed.averageViewsPerPost)
        assertNull(parsed.maxViews)
        assertEquals(mapOf("m1" to 0L), parsed.viewCountsByMessageId)
        assertEquals(mapOf("m1" to 0), parsed.commentCountsByMessageId)
        assertTrue(clientBlankChannelFails())
    }

    private suspend fun clientBlankChannelFails(): Boolean =
        HttpChannelStatisticsApiClient(baseUrl = { "https://api.example.com" }, execute = {
            Result.success("{}")
        }).getStatistics("tok", "   ").isFailure
}
