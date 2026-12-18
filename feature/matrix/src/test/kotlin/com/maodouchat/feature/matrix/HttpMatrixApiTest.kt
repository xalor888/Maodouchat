package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.data.HttpMatrixApi
import com.maodouchat.feature.matrix.domain.MatrixLoginResult
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.normalizeHomeserverUrl
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HttpMatrixApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: HttpMatrixApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = HttpMatrixApi(client = okhttp3.OkHttpClient())
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun response(code: Int, body: String): MockResponse =
        MockResponse.Builder().code(code).body(body).build()

    @Test
    fun `normalizes bare host and paths`() {
        assertEquals("https://matrix.org", normalizeHomeserverUrl("matrix.org"))
        assertEquals("https://matrix.org", normalizeHomeserverUrl("https://matrix.org/"))
        assertEquals("http://127.0.0.1:18008", normalizeHomeserverUrl("http://127.0.0.1:18008"))
        assertEquals("https://matrix.org", normalizeHomeserverUrl("https://matrix.org/_matrix"))
        assertNull(normalizeHomeserverUrl("  "))
    }

    @Test
    fun `login posts password flow and returns session`() = runTest {
        server.enqueue(
            response(
                200,
                """
                {"access_token":"secret-token","user_id":"@alice:example.org",
                 "device_id":"DEVICE1","refresh_token":"refresh"}
                """.trimIndent(),
            ),
        )
        val base = server.url("/").toString().trimEnd('/')
        val result = api.login(base, "alice", "hunter2")
        assertTrue(result is MatrixLoginResult.Success)
        val session = (result as MatrixLoginResult.Success).session
        assertEquals("secret-token", session.accessToken)
        assertEquals("@alice:example.org", session.userId)
        val request = server.takeRequest()
        assertEquals("/_matrix/client/v3/login", request.target)
        val body = request.body!!.utf8()
        assertTrue(body.contains("\"type\":\"m.login.password\""))
        assertTrue(body.contains("\"user\":\"alice\""))
    }

    @Test
    fun `login surfaces server error`() = runTest {
        server.enqueue(
            response(
                403,
                """{"errcode":"M_FORBIDDEN","error":"Invalid password"}""",
            ),
        )
        val base = server.url("/").toString().trimEnd('/')
        val result = api.login(base, "alice", "bad")
        assertTrue(result is MatrixLoginResult.Failure)
        assertTrue((result as MatrixLoginResult.Failure).reason.contains("Invalid password"))
    }

    @Test
    fun `sync parses joined rooms state and timeline`() = runTest {
        server.enqueue(
            response(
                200,
                """
                {
                  "next_batch": "s1",
                  "rooms": {
                    "join": {
                      "!room1:example.org": {
                        "state": {"events": [
                          {"type":"m.room.name","content":{"name":"Team"}},
                          {"type":"m.room.topic","content":{"topic":"Work"}},
                          {"type":"m.room.encryption","content":{"algorithm":"m.megolm.v1.aes-sha2"}}
                        ]},
                        "timeline": {"events": [
                          {"type":"m.room.message","origin_server_ts":1700000000000,
                           "content":{"msgtype":"m.text","body":"hello"}}
                        ]},
                        "unread_notifications": {"notification_count": 3}
                      }
                    }
                  }
                }
                """.trimIndent(),
            ),
        )
        val session = MatrixSession(server.url("/").toString().trimEnd('/'), "@alice:example.org", "D", "token")
        val result = api.sync(session, since = null)
        assertEquals("s1", result.nextBatch)
        val room = result.rooms.single()
        assertEquals("!room1:example.org", room.roomId)
        assertEquals("Team", room.name)
        assertEquals("Work", room.topic)
        assertEquals("hello", room.lastMessage)
        assertEquals(1700000000000L, room.lastMessageTimestamp)
        assertEquals(3L, room.unreadCount)
        assertTrue(room.isEncrypted)
    }

    @Test
    fun `incremental sync carries since and auth header`() = runTest {
        server.enqueue(response(200, """{"next_batch":"s2","rooms":{}}"""))
        val session = MatrixSession(server.url("/").toString().trimEnd('/'), "@a:b", "D", "token")
        val result = api.sync(session, since = "s1", timeoutMs = 30_000)
        assertEquals("s2", result.nextBatch)
        val request = server.takeRequest()
        assertTrue(request.target.startsWith("/_matrix/client/v3/sync?"))
        assertTrue(request.target.contains("since=s1"))
        assertTrue(request.target.contains("timeout=30000"))
        assertEquals("Bearer token", request.headers["Authorization"])
    }

    @Test
    fun `sync accepts initial room state delivered in timeline events`() = runTest {
        server.enqueue(
            response(
                200,
                """
                {
                  "next_batch": "s2",
                  "rooms": {
                    "join": {
                      "!room2:example.org": {
                        "state": {"events": []},
                        "timeline": {"events": [
                          {"type":"m.room.name","content":{"name":"Timeline Name"}},
                          {"type":"m.room.message","content":{"msgtype":"m.text","body":"hi"}}
                        ]}
                      }
                    }
                  }
                }
                """.trimIndent(),
            ),
        )
        val session = MatrixSession(server.url("/").toString().trimEnd('/'), "@alice:example.org", "D", "token")
        val result = api.sync(session, since = null)
        assertEquals("Timeline Name", result.rooms.single().name)
    }

    @Test
    fun `send text uses txn id path and returns event id`() = runTest {
        server.enqueue(response(200, """{"event_id":"${'$'}event1"}"""))
        val session = MatrixSession(server.url("/").toString().trimEnd('/'), "@a:b", "D", "token")
        val message = api.sendTextMessage(session, "!room1:example.org", "hi", transactionId = "txn-1")
        assertEquals("\$event1", message.eventId)
        assertEquals("hi", message.body)
        val request = server.takeRequest()
        assertEquals(
            "/_matrix/client/v3/rooms/%21room1%3Aexample.org/send/m.room.message/txn-1",
            request.target,
        )
        val body = request.body!!.utf8()
        assertTrue(body.contains("\"msgtype\":\"m.text\""))
        assertTrue(body.contains("\"body\":\"hi\""))
    }

    @Test
    fun `messages page parses chunk end token and from query`() = runTest {
        server.enqueue(
            response(
                200,
                """
                {
                  "chunk": [
                    {"type":"m.room.message","event_id":"${'$'}new","room_id":"!room1:example.org",
                     "sender":"@bob:example.org","origin_server_ts":2000,
                     "content":{"msgtype":"m.text","body":"newer"}},
                    {"type":"m.room.message","event_id":"${'$'}old","room_id":"!room1:example.org",
                     "sender":"@alice:example.org","origin_server_ts":1000,
                     "content":{"msgtype":"m.text","body":"older"}}
                  ],
                  "start": "s0",
                  "end": "tok+1="
                }
                """.trimIndent(),
            ),
        )
        val session = MatrixSession(server.url("/").toString().trimEnd('/'), "@alice:example.org", "D", "token")

        val page = api.fetchMessagesPage(session, "!room1:example.org", from = "prev/token", limit = 25)

        // Server order is newest-first; the page is returned chronologically.
        assertEquals(listOf("\$old", "\$new"), page.messages.map { it.eventId })
        assertEquals("older", page.messages.first().body)
        assertEquals(true, page.messages.last().isOwn.not())
        assertEquals("tok+1=", page.nextFrom)
        assertTrue(page.hasMore)
        val request = server.takeRequest()
        assertTrue(request.target.startsWith("/_matrix/client/v3/rooms/%21room1%3Aexample.org/messages?"))
        assertTrue(request.target.contains("dir=b"))
        assertTrue(request.target.contains("limit=25"))
        assertTrue(request.target.contains("from=prev%2Ftoken"))
    }

    @Test
    fun `messages page without end is the last page`() = runTest {
        server.enqueue(
            response(
                200,
                """
                {"chunk":[{"type":"m.room.message","event_id":"${'$'}only","sender":"@a:b",
                  "origin_server_ts":1,"content":{"msgtype":"m.text","body":"only"}}]}
                """.trimIndent(),
            ),
        )
        val session = MatrixSession(server.url("/").toString().trimEnd('/'), "@a:b", "D", "token")

        val page = api.fetchMessagesPage(session, "!room1:example.org", from = null)

        assertEquals(listOf("\$only"), page.messages.map { it.eventId })
        assertNull(page.nextFrom)
        assertTrue(!page.hasMore)
        val request = server.takeRequest()
        assertTrue(request.target.contains("dir=b"))
        assertTrue(!request.target.contains("from="))
    }

    @Test
    fun `messages page skips non message events and blank bodies`() = runTest {
        server.enqueue(
            response(
                200,
                """
                {"chunk":[
                  {"type":"m.room.member","event_id":"${'$'}m","sender":"@a:b","content":{"membership":"join"}},
                  {"type":"m.room.message","event_id":"${'$'}blank","sender":"@a:b",
                   "origin_server_ts":1,"content":{"msgtype":"m.text","body":"  "}},
                  {"type":"m.room.message","event_id":"${'$'}ok","sender":"@a:b",
                   "origin_server_ts":2,"content":{"msgtype":"m.text","body":"kept"}}
                ],"end":"n1"}
                """.trimIndent(),
            ),
        )
        val session = MatrixSession(server.url("/").toString().trimEnd('/'), "@a:b", "D", "token")

        val page = api.fetchMessagesPage(session, "!room1:example.org", from = null)

        assertEquals(listOf("\$ok"), page.messages.map { it.eventId })
        assertEquals("n1", page.nextFrom)
    }

    @Test
    fun `malformed messages body yields an empty last page instead of crashing`() = runTest {
        server.enqueue(response(200, "<html>not json</html>"))
        val session = MatrixSession(server.url("/").toString().trimEnd('/'), "@a:b", "D", "token")

        val page = api.fetchMessagesPage(session, "!room1:example.org", from = "n1")

        assertTrue(page.messages.isEmpty())
        assertNull(page.nextFrom)
        assertTrue(!page.hasMore)
    }
}
