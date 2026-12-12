package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAiMcpRouting
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createDefaultUsers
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
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `/v1/mcp` 服务端路由：MCP 规范要求的 initialize / tools/list / tools/call。
 *
 * 第 1 轮只做了客户端与工具暴露（domain 侧 McpToolServer），服务端没有 HTTP 入口。
 * 这里起一个本地 H2 的 Ktor 应用（不占 8080），用 JSON-RPC 走完三个方法。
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
        // 登录态用生产同一套路由装配（测试里只需要 auth 与 /v1/mcp）。
        configureRouting(userRepo, PostRepository())
        configureAiMcpRouting(userRepo = userRepo, postRepo = PostRepository())
    }

    private suspend fun ApplicationTestBuilder.login(): String =
        Json.parseToJsonElement(loginJson().toString()).jsonObject["token"]!!.jsonPrimitive.content

    private suspend fun ApplicationTestBuilder.loginJson() = Json.parseToJsonElement(
        client.post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"alex@example.com","password":"password123"}""")
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.bodyAsText()
    ).jsonObject

    private suspend fun ApplicationTestBuilder.rpc(token: String?, body: String) = client.post("/v1/mcp") {
        contentType(ContentType.Application.Json)
        if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
        setBody(body)
    }

    @Test
    fun `initialize tools list and tools call over json rpc`() = testApplication {
        application { mcpModule() }
        val token = login()

        val init = rpc(
            token,
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}"""
        )
        assertEquals(HttpStatusCode.OK, init.status, init.bodyAsText())
        val initJson = Json.parseToJsonElement(init.bodyAsText()).jsonObject
        assertEquals("2.0", initJson["jsonrpc"]!!.jsonPrimitive.content)
        val initResult = initJson["result"]!!.jsonObject
        assertTrue(initResult["protocolVersion"]!!.jsonPrimitive.content.isNotBlank())
        assertTrue(initResult["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content.isNotBlank())

        val list = rpc(token, """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""")
        assertEquals(HttpStatusCode.OK, list.status, list.bodyAsText())
        val tools = Json.parseToJsonElement(list.bodyAsText())
            .jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(53, tools.size, "tools/list 必须暴露全部 53 个工具（第 1 轮说的 55 是数错了）")
        val names = tools.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(names.size, names.distinct().size, "工具名不能重复")
        tools.forEach { tool ->
            val spec = tool.jsonObject
            assertTrue(spec["description"]!!.jsonPrimitive.content.isNotBlank())
            assertEquals("object", spec["inputSchema"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        }

        val call = rpc(
            token,
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_chats","arguments":{}}}"""
        )
        assertEquals(HttpStatusCode.OK, call.status, call.bodyAsText())
        val callResult = Json.parseToJsonElement(call.bodyAsText()).jsonObject["result"]!!.jsonObject
        assertEquals(false, callResult["isError"]!!.jsonPrimitive.content.toBoolean(), callResult.toString())
        val text = callResult["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(text.isNotBlank(), "只读工具必须有真实结果")
        assertTrue(!text.startsWith("Error:"), text)
    }

    @Test
    fun `read only tool returns real seeded data`() = testApplication {
        application { mcpModule() }
        val session = loginJson()
        val token = session["token"]!!.jsonPrimitive.content
        val userId = session["userId"]!!.jsonPrimitive.content
        val call = rpc(
            token,
            """{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"get_me","arguments":{}}}"""
        )
        assertEquals(HttpStatusCode.OK, call.status, call.bodyAsText())
        val text = Json.parseToJsonElement(call.bodyAsText())
            .jsonObject["result"]!!.jsonObject["content"]!!.jsonArray
            .first().jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(text.contains(userId), "get_me 必须返回当前登录账号 $userId：$text")
    }

    @Test
    fun `missing token is rejected`() = testApplication {
        application { mcpModule() }
        val response = rpc(null, """{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}""")
        assertEquals(HttpStatusCode.Unauthorized, response.status, response.bodyAsText())
    }

    @Test
    fun `write tool is refused without in app approval`() = testApplication {
        application { mcpModule() }
        val token = login()
        val response = rpc(
            token,
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"send_text_message","arguments":{"chatId":"c1","text":"hi"}}}"""
        )
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val body = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        val result = body["result"]?.jsonObject
        val error = body["error"]?.jsonObject
        assertTrue(
            (result != null && result["isError"]!!.jsonPrimitive.content.toBoolean()) || error != null,
            "写工具不能绕过本机审批直接执行：$body"
        )
    }

    @Test
    fun `unknown method and unknown tool are protocol errors`() = testApplication {
        application { mcpModule() }
        val token = login()
        val method = rpc(token, """{"jsonrpc":"2.0","id":5,"method":"nope","params":{}}""")
        val methodJson = Json.parseToJsonElement(method.bodyAsText()).jsonObject
        assertEquals(-32601, methodJson["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)

        val tool = rpc(
            token,
            """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"no_such_tool","arguments":{}}}"""
        )
        val toolJson = Json.parseToJsonElement(tool.bodyAsText()).jsonObject
        assertEquals(-32602, toolJson["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
    }

    @Test
    fun `notification without id returns no body`() = testApplication {
        application { mcpModule() }
        val token = login()
        val response = rpc(token, """{"jsonrpc":"2.0","method":"notifications/initialized","params":{}}""")
        assertEquals(HttpStatusCode.Accepted, response.status, response.bodyAsText())
        assertTrue(response.bodyAsText().isBlank())
    }
}
