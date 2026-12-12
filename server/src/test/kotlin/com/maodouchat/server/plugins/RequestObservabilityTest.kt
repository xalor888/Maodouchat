package com.maodouchat.server.plugins

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 请求级可观测性：每个响应都带 trace id、合法客户端 id 透传、非法值被替换，
 * 500 响应的 `internal_error:<id>` 与响应头/日志是同一个 id；慢请求阈值边界不滞后。
 */
class RequestObservabilityTest {

    @Test
    fun `every response carries a request id and echoes only clean client ids`() = testApplication {
        application {
            configureRequestObservability()
            routing {
                get("/api/ping") { call.respondText("pong") }
                get("/health/live") { call.respondText("ok") }
            }
        }

        val auto = client.get("/api/ping")
        assertEquals(HttpStatusCode.OK, auto.status)
        val autoId = assertNotNull(auto.headers[REQUEST_ID_HEADER])
        assertTrue(UUID_PATTERN.matches(autoId), "自动生成的 id 应是 UUID：$autoId")

        val echoed = client.get("/api/ping") { header(REQUEST_ID_HEADER, "client-trace-1234") }
        assertEquals("client-trace-1234", echoed.headers[REQUEST_ID_HEADER])

        val cleaned = client.get("/api/ping") { header(REQUEST_ID_HEADER, "bad id with spaces") }
        val cleanedId = assertNotNull(cleaned.headers[REQUEST_ID_HEADER])
        assertNotEquals("bad id with spaces", cleanedId)
        assertTrue(UUID_PATTERN.matches(cleanedId), "非法回传值必须被替换成新 UUID：$cleanedId")

        // 非 /api 的请求也要有 id（慢请求/错误日志靠它对上具体请求）。
        val health = client.get("/health/live")
        assertNotNull(health.headers[REQUEST_ID_HEADER])
    }

    @Test
    fun `server error code shares the same request id as the response header`() = testApplication {
        application {
            configureSerialization()
            configureStatusPages()
            configureRequestObservability()
            routing {
                get("/api/boom") { error("boom") }
            }
        }

        val response = client.get("/api/boom")
        assertEquals(HttpStatusCode.InternalServerError, response.status)
        val requestId = assertNotNull(response.headers[REQUEST_ID_HEADER])
        assertTrue(
            response.bodyAsText().contains("internal_error:$requestId"),
            "500 响应体应携带同一个 reqId，便于用响应头在日志里定位",
        )
    }

    @Test
    fun `slow threshold boundary and log sampling`() {
        assertFalse(isSlowRequest(999, 1000))
        assertTrue(isSlowRequest(1000, 1000))
        assertTrue(isSlowRequest(5000, 1000))
        assertFalse(isSlowRequest(5000, 0), "阈值 0 表示关闭慢请求告警")
        assertFalse(isSlowRequest(5000, -1))

        assertTrue(shouldLogRequest(isApi = true, slow = false, status = 200))
        assertFalse(shouldLogRequest(isApi = false, slow = false, status = 200))
        assertTrue(shouldLogRequest(isApi = false, slow = true, status = 200))
        assertTrue(shouldLogRequest(isApi = false, slow = false, status = 404))
    }

    private companion object {
        val UUID_PATTERN =
            Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
