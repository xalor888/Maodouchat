package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAiMcpRouting
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.createDefaultUsers
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 真 PostgreSQL 集成：MCP 的 tools/call 必须读到数据库里的真实会话与动态，
 * 而不是 H2 或 mock。
 */
@Tag("postgres")
class PostgresAiMcpRouteTest {

    @Test
    fun `mcp tools call reads real postgres data`() = runBlocking {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        val schema = "maodou_it_mcp_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_it_mcp_[a-f0-9]{12}$")))

        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"

        try {
            System.setProperty("DATABASE_URL", scopedUrl)
            System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
            System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
            System.setProperty("SEED_DEMO_USERS", "true")
            System.setProperty("MAINTENANCE_RUNNER_ENABLED", "false")
            System.setProperty(
                "STORAGE_DIR",
                java.nio.file.Files.createTempDirectory("maodouchat-pg-mcp-").toString()
            )
            Database.connect(scopedUrl, driver = ServerConfig.databaseDriver)
            initDatabase()
            val userRepo = UserRepository()
            userRepo.createDefaultUsers()
            val chat = ConversationCreationRepository().create(
                participantIds = listOf("u1", "u2"),
                creatorId = "u1"
            )
            val privateGroup = ConversationCreationRepository().create(
                participantIds = listOf("u2", "u3"),
                isGroup = true,
                groupName = "pg private group",
                creatorId = "u2"
            )
            val post = PostRepository().createPost("u2", "real postgres mcp post", emptyList(), "PUBLIC")

            testApplication {
                application {
                    configureAuthentication()
                    configureSerialization()
                    configureStatusPages()
                    configureRouting(userRepo, PostRepository())
                    configureAiMcpRouting(userRepo = userRepo, postRepo = PostRepository())
                }

                val token = login()
                val init = rpc(
                    token,
                    """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"pg-test","version":"1"}}}"""
                )
                assertEquals(HttpStatusCode.OK, init.status, init.bodyAsText())
                assertEquals(
                    "2025-06-18",
                    Json.parseToJsonElement(init.bodyAsText()).jsonObject["result"]!!
                        .jsonObject["protocolVersion"]!!.jsonPrimitive.content
                )

                val list = rpc(token, """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""")
                val tools = Json.parseToJsonElement(list.bodyAsText())
                    .jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
                assertEquals(10, tools.size, "对外只读工具清单应为 10 个")

                val chats = rpc(
                    token,
                    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_chats","arguments":{}}}"""
                )
                val chatsText = toolText(chats.bodyAsText())
                assertTrue(chatsText.contains(chat.id), "PostgreSQL 里的会话必须被 list_chats 读到：$chatsText")

                val chatCall = rpc(
                    token,
                    """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"get_chat","arguments":{"chatId":"${chat.id}"}}}"""
                )
                assertTrue(toolText(chatCall.bodyAsText()).contains("u2"))

                val posts = rpc(
                    token,
                    """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"list_posts","arguments":{"limit":10}}}"""
                )
                assertTrue(
                    toolText(posts.bodyAsText()).contains(post.id),
                    "PostgreSQL 里的动态必须被 list_posts 读到"
                )

                val postCall = rpc(
                    token,
                    """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"get_post","arguments":{"postId":"${post.id}"}}}"""
                )
                assertTrue(toolText(postCall.bodyAsText()).contains("real postgres mcp post"))

                val denied = rpc(
                    token,
                    """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"get_chat","arguments":{"chatId":"${privateGroup.id}"}}}"""
                )
                val deniedResult = Json.parseToJsonElement(denied.bodyAsText())
                    .jsonObject["result"]!!.jsonObject
                assertEquals(true, deniedResult["isError"]!!.jsonPrimitive.content.toBoolean())
            }
        } finally {
            try {
                DriverManager.getConnection(baseUrl).use { connection ->
                    connection.createStatement().use {
                        it.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE")
                    }
                }
            } catch (_: Exception) {
                // Best-effort cleanup; the test result has already been recorded.
            }
        }
    }

    private suspend fun ApplicationTestBuilder.login(): String {
        val response = client.post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"alex@example.com","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return Json.parseToJsonElement(response.bodyAsText())
            .jsonObject["token"]!!.jsonPrimitive.content
    }

    private suspend fun ApplicationTestBuilder.rpc(token: String, body: String) =
        client.post("/v1/mcp") {
            header(HttpHeaders.Accept, "application/json, text/event-stream")
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody(body)
        }

    private fun toolText(body: String): String =
        Json.parseToJsonElement(body)
            .jsonObject["result"]!!.jsonObject["content"]!!.jsonArray
            .first().jsonObject["text"]!!.jsonPrimitive.content
}
