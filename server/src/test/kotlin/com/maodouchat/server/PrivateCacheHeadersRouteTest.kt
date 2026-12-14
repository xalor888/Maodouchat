package com.maodouchat.server

import com.maodouchat.server.plugins.CachingPlugin
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.server.application.install
import io.ktor.server.application.call
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * P1-SRV-04：开发者私有端点不得被共享代理/CDN 缓存；公共状态与静态资源保持 public。
 */
class PrivateCacheHeadersRouteTest {

    private fun ApplicationTestBuilder.cachingProbeApp() {
        application {
            install(CachingPlugin)
            routing {
                get("/api/developer/health") { call.respondText("health") }
                get("/api/developer/capabilities") { call.respondText("capabilities") }
                get("/api/public/status") { call.respondText("status") }
                get("/assets/app.js") { call.respondText("asset") }
            }
        }
    }

    private fun assertPrivateNoStore(response: HttpResponse, label: String) {
        assertEquals("private, no-store", response.headers[HttpHeaders.CacheControl], label)
        assertEquals("Authorization, X-Bot-Token", response.headers[HttpHeaders.Vary], label)
    }

    @Test
    fun `developer endpoints are private no-store with vary with and without credentials`() = testApplication {
        cachingProbeApp()
        listOf("/api/developer/health", "/api/developer/capabilities").forEach { path ->
            val anonymous = client.get(path)
            assertPrivateNoStore(anonymous, "$path anonymous")
            assertFalse(anonymous.headers[HttpHeaders.CacheControl].orEmpty().contains("public"), path)

            val credentialed = client.get(path) {
                header(HttpHeaders.Authorization, "Bearer test-token")
                header("X-Bot-Token", "test-bot-token")
            }
            assertPrivateNoStore(credentialed, "$path credentialed")
            assertFalse(credentialed.headers[HttpHeaders.CacheControl].orEmpty().contains("public"), path)
        }
    }

    @Test
    fun `public status and static assets keep public cache headers`() = testApplication {
        cachingProbeApp()
        val status = client.get("/api/public/status")
        assertEquals("public, max-age=30", status.headers[HttpHeaders.CacheControl], "/api/public/status")

        val asset = client.get("/assets/app.js")
        assertEquals("public, max-age=86400, must-revalidate", asset.headers[HttpHeaders.CacheControl], "/assets/")
    }
}
