package com.maodouchat.server

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.service.RuntimeConfigService
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 维护模式的**端到端**拦截（`MaintenanceGateTest` 只测纯函数，这里测接线）。
 *
 * 为什么必须有这一层：`MaintenanceGate.shouldBlock` 的单元测试证明"给它 true 它会拦"，
 * 但**证明不了它被接进了请求管线**。Round 277 之前正是这种情况——守卫函数存在，
 * 143 条写路由里只有 18 条真的调用了它。
 */
class MaintenanceGateRouteTest : ServerAuthzMatrixSupport() {

    @Test
    fun `write is rejected with MAINTENANCE while read still works`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val token = client.login("alex@example.com")
        AdminAccess.grantAdmin("u1")
        RuntimeConfigService.invalidate()
        try {
            assertTrue(
                RuntimeConfigService.set(RuntimeConfigService.KEY_MAINTENANCE_MODE, "true", "u1"),
                "测试前置：应能把维护模式打开",
            )

            // 写：任意 /api 写路由都应 503 + MAINTENANCE（这里用"加好友"举例，它与维护无关，纯看拦截）
            val write = client.post("/api/friends/requests") {
                header(HttpHeaders.Authorization, bearer(token))
                contentType(ContentType.Application.Json)
                setBody("""{"userId":"u2"}""")
            }
            assertEquals(HttpStatusCode.ServiceUnavailable, write.status, write.bodyAsText())
            assertTrue(
                write.bodyAsText().contains("MAINTENANCE"),
                "响应体应带 MAINTENANCE 错误码：${write.bodyAsText()}",
            )

            // 读：不受影响
            val read = client.get("/api/chats") { header(HttpHeaders.Authorization, bearer(token)) }
            assertEquals(HttpStatusCode.OK, read.status, "维护中读请求必须放行")

            // admin 写：必须放行，否则运维无法关掉维护模式
            val admin = client.post("/api/admin/announcements") {
                header(HttpHeaders.Authorization, bearer(token))
                contentType(ContentType.Application.Json)
                setBody("""{"title":"t","text":"x"}""")
            }
            assertTrue(
                admin.status != HttpStatusCode.ServiceUnavailable,
                "admin 写路径不得被维护模式拦——否则开关无法关闭；实际 ${admin.status}：${admin.bodyAsText()}",
            )
        } finally {
            RuntimeConfigService.set(RuntimeConfigService.KEY_MAINTENANCE_MODE, "false", "u1")
            RuntimeConfigService.invalidate()
            AdminAccess.revokeAdmin("u1")
        }
    }
}
