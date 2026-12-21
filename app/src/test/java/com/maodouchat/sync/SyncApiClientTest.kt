package com.maodouchat.sync

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.HttpResult
import com.maodouchat.core.realtime.SyncAckResponse
import com.maodouchat.core.realtime.SyncEventKind
import com.maodouchat.core.realtime.SyncPage
import com.maodouchat.network.ApiService
import com.maodouchat.network.api.SyncApiClient
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncApiClientTest {

    @Test
    fun `buildFetchRequest builds expected url query clamping encoding and auth header`() {
        val req = SyncApiClient.buildFetchRequest(
            baseUrl = "https://sync.example.test/",
            token = "jwt-token",
            since = -5L,
            limit = 9_999,
            conversationId = "grp alpha/1",
        )

        assertEquals("GET", req.method)
        assertEquals("Bearer jwt-token", req.header("Authorization"))
        assertEquals("https://sync.example.test/api/v2/sync", req.url.toString().substringBefore('?'))
        assertEquals("0", req.url.queryParameter("since"))
        assertEquals("500", req.url.queryParameter("limit"))
        assertEquals("grp alpha/1", req.url.queryParameter("conversationId"))
    }

    @Test
    fun `buildFetchRequest omits blank conversationId`() {
        val req = SyncApiClient.buildFetchRequest(
            baseUrl = "https://sync.example.test",
            token = "jwt-token",
            since = 12L,
            limit = 50,
            conversationId = "   ",
        )

        assertEquals(
            "https://sync.example.test/api/v2/sync?since=12&limit=50",
            req.url.toString(),
        )
    }

    @Test
    fun `buildAckRequest encodes pts JSON body and sets bearer auth`() {
        val req = SyncApiClient.buildAckRequest(
            baseUrl = "https://sync.example.test/",
            token = "jwt-token",
            pts = 88L,
        )

        assertEquals("POST", req.method)
        assertEquals("https://sync.example.test/api/v2/sync/ack", req.url.toString())
        assertEquals("Bearer jwt-token", req.header("Authorization"))
        val buffer = Buffer()
        req.body!!.writeTo(buffer)
        assertEquals("""{"pts":88}""", buffer.readUtf8())
    }

    @Test
    fun `ApiService json parses server sync payloads and executeForText maps 409 DEVICE_NOT_READY`() = runTest {
        val rawPage = """
            {"events":[{"pts":3,"kind":"GROUP_MESSAGE","conversationId":"grp_1","payloadRef":"msg_3","createdAt":123456}],"nextPts":3,"hasMore":false}
        """.trimIndent()
        val page = ApiService.json.decodeFromString(SyncPage.serializer(), rawPage)
        assertEquals(1, page.events.size)
        assertEquals(SyncEventKind.GROUP_MESSAGE, page.events[0].kind)
        assertEquals(3L, page.nextPts)
        assertFalse(page.hasMore)

        val ack = ApiService.json.decodeFromString(SyncAckResponse.serializer(), """{"pts":3}""")
        assertEquals(3L, ack.pts)

        val req = SyncApiClient.buildFetchRequest("https://sync.example.test", "jwt", since = 0L, limit = 100)
        val result = ApiService.executeForText(req, "sync") {
            HttpResult(
                code = 409,
                isSuccessful = false,
                body = """{"error":"当前登录会话尚未绑定已确认设备","code":"DEVICE_NOT_READY"}""",
            )
        }
        val error = result.exceptionOrNull()
        assertTrue("expected ApiException, actual $error", error is ApiException)
        error as ApiException
        assertEquals(ApiFailureKind.HTTP, error.kind)
        assertEquals(409, error.statusCode)
        assertEquals("DEVICE_NOT_READY", error.serverCode)
    }
}
