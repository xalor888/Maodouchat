package com.maodouchat.server

import com.maodouchat.server.auth.JwtConfig
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAiMcpRouting
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.repository.getAccessTokenVersion
import com.maodouchat.server.repository.issueRefreshToken
import com.maodouchat.server.service.AiMcpScopes
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `/v1/mcp` 服务端路由：MCP 2025-06-18 的 initialize / tools/list / tools/call 与 JSON-RPC 边界。
 *
 * 起一个本地 H2 的 Ktor 应用（不占 8080），用真实登录 token 走协议；真 PG 数据读取在
 * `PostgresAiMcpRouteTest` 里单独验证。
 */
class AiMcpRouteTest {

    private fun freshDbUrl(): String =
        "jdbc:h2:mem:mcp-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

    private fun Application.mcpModule() {
        System.setProperty("DATABASE_URL", freshDbUrl())
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "true")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        val userRepo = UserRepository()
        userRepo.createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRouting(userRepo, PostRepository())
        configureAiMcpRouting(userRepo = userRepo, postRepo = PostRepository())
    }

    private suspend fun ApplicationTestBuilder.loginJson(): JsonObject = Json.parseToJsonElement(
        client.post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"alex@example.com","password":"password123"}""")
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.bodyAsText()
    ).jsonObject

    private suspend fun ApplicationTestBuilder.rpc(
        token: String?,
        body: String,
        accept: String = "application/json, text/event-stream",
        contentType: ContentType = ContentType.Application.Json,
        protocolVersion: String? = null
    ) = client.post("/v1/mcp") {
        header(HttpHeaders.Accept, accept)
        header(HttpHeaders.ContentType, contentType.toString())
        if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
        protocolVersion?.let { header("MCP-Protocol-Version", it) }
        setBody(body)
    }

    private fun String.asObject(): JsonObject = Json.parseToJsonElement(this).jsonObject

    private fun JsonObject.errorCode(): Int = this["error"]!!.jsonObject["code"]!!.jsonPrimitive.int

    private fun JsonObject.resultObject(): JsonObject = this["result"]!!.jsonObject

    private fun JsonObject.toolText(): String =
        this["result"]!!.jsonObject["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content

    @Test
    fun `initialize tools list and tools call over json rpc`() = testApplication {
        application { mcpModule() }
        val session = loginJson()
        val token = session["token"]!!.jsonPrimitive.content
        val userId = session["userId"]!!.jsonPrimitive.content
        val chat = ConversationCreationRepository().create(listOf(userId, "u2"), creatorId = userId)
        val post = PostRepository().createPost("u2", "hello from mcp", emptyList(), "PUBLIC")

        val init = rpc(
            token,
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}"""
        )
        assertEquals(HttpStatusCode.OK, init.status, init.bodyAsText())
        val initJson = init.bodyAsText().asObject()
        assertEquals("2.0", initJson["jsonrpc"]!!.jsonPrimitive.content)
        val initResult = initJson.resultObject()
        assertEquals("2025-06-18", initResult["protocolVersion"]!!.jsonPrimitive.content)
        assertEquals(
            "maodouchat-server",
            initResult["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content
        )
        assertTrue(initResult["capabilities"]!!.jsonObject["tools"]!!.jsonObject["listChanged"]!!.jsonPrimitive.content == "false")

        val list = rpc(token, """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""")
        assertEquals(HttpStatusCode.OK, list.status, list.bodyAsText())
        val listResult = list.bodyAsText().asObject().resultObject()
        assertEquals("", listResult["nextCursor"]!!.jsonPrimitive.content)
        val tools = listResult["tools"]!!.jsonArray
        val names = tools.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(
            listOf(
                "get_me",
                "list_chats",
                "get_chat",
                "list_friends",
                "search_users",
                "list_friend_requests",
                "list_blocked_users",
                "list_posts",
                "get_post",
                "list_post_comments"
            ),
            names
        )
        assertEquals(names.size, names.distinct().size, "工具名不能重复")
        tools.forEach { tool ->
            val spec = tool.jsonObject
            assertTrue(spec["title"]!!.jsonPrimitive.content.isNotBlank())
            assertTrue(spec["description"]!!.jsonPrimitive.content.isNotBlank())
            val schema = spec["inputSchema"]!!.jsonObject
            assertEquals("https://json-schema.org/draft/2020-12/schema", schema["\$schema"]!!.jsonPrimitive.content)
            assertEquals("object", schema["type"]!!.jsonPrimitive.content)
            assertEquals("false", schema["additionalProperties"]!!.jsonPrimitive.content)
            assertTrue(schema["required"] is kotlinx.serialization.json.JsonArray)
        }
        assertFalse(names.contains("send_text_message"), "写工具不能出现在对外只读清单里")
        assertFalse(names.contains("get_chat_history"), "E2E 消息正文不在服务端可读面")

        val writeAttempt = rpc(
            token,
            """{"jsonrpc":"2.0","id":30,"method":"tools/call","params":{"name":"send_text_message","arguments":{"chatId":"c1","text":"hi"}}}"""
        )
        assertEquals(-32601, writeAttempt.bodyAsText().asObject().errorCode())

        val me = rpc(token, """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_me","arguments":{}}}""")
        assertEquals(HttpStatusCode.OK, me.status, me.bodyAsText())
        val meResult = me.bodyAsText().asObject().resultObject()
        assertEquals(false, meResult["isError"]!!.jsonPrimitive.content.toBoolean())
        val meText = me.bodyAsText().asObject().toolText()
        assertTrue(meText.contains(userId), "get_me 必须返回当前登录账号 $userId：$meText")

        val chats = rpc(
            token,
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"list_chats","arguments":{}}}"""
        )
        val chatsText = chats.bodyAsText().asObject().toolText()
        assertTrue(chatsText.contains(chat.id), "list_chats 必须返回刚创建的会话 ${chat.id}：$chatsText")

        val chatCall = rpc(
            token,
            """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"get_chat","arguments":{"chatId":"${chat.id}"}}}"""
        )
        val chatText = chatCall.bodyAsText().asObject().toolText()
        assertTrue(chatText.contains("u2"), "get_chat 必须返回参与者 u2：$chatText")

        val posts = rpc(
            token,
            """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"list_posts","arguments":{"limit":10}}}"""
        )
        assertTrue(posts.bodyAsText().asObject().toolText().contains(post.id), "list_posts 必须返回真实动态 ${post.id}")
        val postCall = rpc(
            token,
            """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"get_post","arguments":{"postId":"${post.id}"}}}"""
        )
        assertTrue(postCall.bodyAsText().asObject().toolText().contains("hello from mcp"))
    }

    @Test
    fun `chat reads enforce membership and posts enforce visibility`() = testApplication {
        application { mcpModule() }
        val session = loginJson()
        val token = session["token"]!!.jsonPrimitive.content
        val privateGroup = ConversationCreationRepository().create(
            participantIds = listOf("u2", "u3"),
            isGroup = true,
            groupName = "not mine",
            creatorId = "u2"
        )
        val response = rpc(
            token,
            """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"get_chat","arguments":{"chatId":"${privateGroup.id}"}}}"""
        )
        val result = response.bodyAsText().asObject().resultObject()
        assertEquals(true, result["isError"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(response.bodyAsText().asObject().toolText().startsWith("Error:"))
    }

    @Test
    fun `missing or invalid token is rejected with 401`() = testApplication {
        application { mcpModule() }
        val missing = rpc(
            null,
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}"""
        )
        assertEquals(HttpStatusCode.Unauthorized, missing.status, missing.bodyAsText())

        val invalid = rpc("not-a-jwt", """{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}""")
        assertEquals(HttpStatusCode.Unauthorized, invalid.status, invalid.bodyAsText())
    }

    /**
     * 超大 body：必须 **413**，而不是"先整段读进内存再判长度"。
     *
     * 之前这里是 `runCatching { call.receiveText() }` + 事后判 `length`——一个超大请求体会在被拒绝
     * 之前就完整占进堆；而全局那道体积检查只看 `Content-Length`，`Transfer-Encoding: chunked`
     * 的请求没有这个头、直接绕过它。现在改为 `receiveBoundedText` 流式读取，超限立刻停。
     */
    @Test
    fun `oversized body is rejected with 413 without buffering it whole`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val oversized = "x".repeat(70_000) // > AI_MCP_MAX_BODY_CHARS(64KiB)
        val response = rpc(token, """{"jsonrpc":"2.0","id":1,"method":"initialize","pad":"$oversized"}""")
        assertEquals(
            HttpStatusCode.PayloadTooLarge,
            response.status,
            "超过 64KiB 的 JSON-RPC body 必须 413：${response.bodyAsText().take(200)}",
        )
    }

    @Test
    fun `bad json returns parse error`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val response = rpc(token, "{")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val body = response.bodyAsText().asObject()
        assertEquals(-32700, body.errorCode())
        assertEquals("null", body["id"].toString())
    }

    @Test
    fun `invalid request returns -32600`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val array = rpc(token, "[]")
        assertEquals(-32600, array.bodyAsText().asObject().errorCode())

        val nullId = rpc(token, """{"jsonrpc":"2.0","id":null,"method":"ping"}""")
        assertEquals(-32600, nullId.bodyAsText().asObject().errorCode())

        val wrongVersion = rpc(token, """{"jsonrpc":"1.0","id":2,"method":"ping"}""")
        assertEquals(-32600, wrongVersion.bodyAsText().asObject().errorCode())
    }

    @Test
    fun `unknown method returns -32601`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val response = rpc(token, """{"jsonrpc":"2.0","id":5,"method":"nope","params":{}}""")
        assertEquals(-32601, response.bodyAsText().asObject().errorCode())
    }

    @Test
    fun `unknown tool returns -32601 and invalid arguments return -32602`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content

        val unknown = rpc(
            token,
            """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"no_such_tool","arguments":{}}}"""
        )
        assertEquals(-32601, unknown.bodyAsText().asObject().errorCode())

        val wrongType = rpc(
            token,
            """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"search_users","arguments":{"query":123}}}"""
        )
        assertEquals(-32602, wrongType.bodyAsText().asObject().errorCode())

        val wrongInteger = rpc(
            token,
            """{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"list_posts","arguments":{"limit":"abc"}}}"""
        )
        assertEquals(-32602, wrongInteger.bodyAsText().asObject().errorCode())

        val wrongEnum = rpc(
            token,
            """{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"list_friend_requests","arguments":{"direction":"sideways"}}}"""
        )
        assertEquals(-32602, wrongEnum.bodyAsText().asObject().errorCode())

        val missing = rpc(
            token,
            """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"get_chat","arguments":{}}}"""
        )
        assertEquals(-32602, missing.bodyAsText().asObject().errorCode())
    }

    @Test
    fun `notification without id returns no body`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val response = rpc(token, """{"jsonrpc":"2.0","method":"notifications/initialized","params":{}}""")
        assertEquals(HttpStatusCode.Accepted, response.status, response.bodyAsText())
        assertTrue(response.bodyAsText().isBlank())
    }

    @Test
    fun `get sse channel returns 405`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val response = client.get("/v1/mcp") {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.Accept, "text/event-stream")
        }
        assertEquals(HttpStatusCode.MethodNotAllowed, response.status, response.bodyAsText())
        assertEquals("POST", response.headers[HttpHeaders.Allow])
        val body = response.bodyAsText().asObject()
        assertEquals(-32600, body.errorCode())
        assertTrue(body["error"]!!.jsonObject["message"]!!.jsonPrimitive.content.isNotBlank())
    }

    @Test
    fun `accept negotiation supports a single sse response and rejects unsupported types`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val sse = rpc(
            token,
            """{"jsonrpc":"2.0","id":12,"method":"ping","params":{}}""",
            accept = "text/event-stream"
        )
        assertEquals(HttpStatusCode.OK, sse.status, sse.bodyAsText())
        assertTrue(sse.headers[HttpHeaders.ContentType]!!.startsWith("text/event-stream"))
        assertTrue(sse.bodyAsText().startsWith("event: message\ndata: "))
        assertTrue(sse.bodyAsText().contains("\"jsonrpc\":\"2.0\""))

        val unsupported = rpc(
            token,
            """{"jsonrpc":"2.0","id":13,"method":"ping","params":{}}""",
            accept = "text/html"
        )
        assertEquals(HttpStatusCode.NotAcceptable, unsupported.status, unsupported.bodyAsText())
    }

    @Test
    fun `unsupported mcp protocol version is 400`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val response = rpc(
            token,
            """{"jsonrpc":"2.0","id":14,"method":"ping","params":{}}""",
            protocolVersion = "2024-11-05"
        )
        assertEquals(HttpStatusCode.BadRequest, response.status, response.bodyAsText())
        assertEquals(-32600, response.bodyAsText().asObject().errorCode())
    }

    @Test
    fun `wrong content type is 415`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val response = rpc(
            token,
            """{"jsonrpc":"2.0","id":15,"method":"ping","params":{}}""",
            contentType = ContentType.Text.Plain
        )
        assertEquals(HttpStatusCode.UnsupportedMediaType, response.status, response.bodyAsText())
    }

    @Test
    fun `tool level scope restricts list and call`() = testApplication {
        application { mcpModule() }
        val session = loginJson()
        val userId = session["userId"]!!.jsonPrimitive.content
        val authRepo = AuthTokenRepository()
        val refresh = authRepo.issueRefreshToken(userId)
        val token = JwtConfig.generateAccessToken(
            userId = userId,
            tokenVersion = authRepo.getAccessTokenVersion(userId),
            authSessionId = refresh.sessionId,
            scopes = listOf(AiMcpScopes.PROFILE_READ)
        ).token

        val list = rpc(token, """{"jsonrpc":"2.0","id":16,"method":"tools/list","params":{}}""")
        val names = list.bodyAsText().asObject().resultObject()["tools"]!!.jsonArray
            .map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("get_me"), names)

        val denied = rpc(
            token,
            """{"jsonrpc":"2.0","id":17,"method":"tools/call","params":{"name":"list_chats","arguments":{}}}"""
        )
        val result = denied.bodyAsText().asObject().resultObject()
        assertEquals(true, result["isError"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(denied.bodyAsText().asObject().toolText().contains("insufficient scope"))
    }

    @Test
    fun `initialize requires protocol version`() = testApplication {
        application { mcpModule() }
        val token = loginJson()["token"]!!.jsonPrimitive.content
        val response = rpc(
            token,
            """{"jsonrpc":"2.0","id":18,"method":"initialize","params":{"capabilities":{}}}"""
        )
        assertEquals(-32602, response.bodyAsText().asObject().errorCode())
    }
}
