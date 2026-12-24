package com.maodouchat.server

import com.maodouchat.server.config.AdminAccess
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 插件 WASM 沙箱**干跑端点**——沙箱内核的第一个生产消费方。
 *
 * 四类边界：管理员跑合法模块 → ok；非管理员 → 403；非法 base64 → 400；超体积 → 413（**按解码后字节判限**）。
 */
class PluginWasmDryRunRouteTest : ServerAuthzMatrixSupport() {

    /** (module (func (export "add") (param i32 i32) (result i32) local.get 0 local.get 1 i32.add)) */
    private val addModule: ByteArray = byteArrayOf(
        0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00,
        0x01, 0x07, 0x01, 0x60, 0x02, 0x7F, 0x7F, 0x01, 0x7F,
        0x03, 0x02, 0x01, 0x00,
        0x07, 0x07, 0x01, 0x03, 0x61, 0x64, 0x64, 0x00, 0x00,
        0x0A, 0x09, 0x01, 0x07, 0x00, 0x20, 0x00, 0x20, 0x01, 0x6A, 0x0B,
    )

    private fun body(b64: String, entry: String = "add") =
        """{"moduleBase64":"$b64","entry":"$entry"}"""

    @Test
    fun `admin can dry-run a valid module`() = testApplication {
        application { moduleUnderTest() }
        AdminAccess.grantAdmin("u1")
        val token = client.login("alex@example.com")
        val resp = client.post("/api/plugins/wasm/dry-run") {
            header(HttpHeaders.Authorization, bearer(token))
            contentType(ContentType.Application.Json)
            setBody(body(Base64.getEncoder().encodeToString(addModule)))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        assertEquals(
            "ok",
            Json.parseToJsonElement(resp.bodyAsText()).jsonObject["status"]!!.jsonPrimitive.content,
            resp.bodyAsText(),
        )
    }

    @Test
    fun `non admin is rejected`() = testApplication {
        application { moduleUnderTest() }
        val token = client.login("alice@example.com")
        val resp = client.post("/api/plugins/wasm/dry-run") {
            header(HttpHeaders.Authorization, bearer(token))
            contentType(ContentType.Application.Json)
            setBody(body(Base64.getEncoder().encodeToString(addModule)))
        }
        assertEquals(HttpStatusCode.Forbidden, resp.status, resp.bodyAsText())
    }

    @Test
    fun `invalid base64 is a bad request`() = testApplication {
        application { moduleUnderTest() }
        AdminAccess.grantAdmin("u1")
        val token = client.login("alex@example.com")
        val resp = client.post("/api/plugins/wasm/dry-run") {
            header(HttpHeaders.Authorization, bearer(token))
            contentType(ContentType.Application.Json)
            setBody(body("not*base64*at*all"))
        }
        assertEquals(HttpStatusCode.BadRequest, resp.status, resp.bodyAsText())
    }

    @Test
    fun `oversized module is rejected by decoded size`() = testApplication {
        application { moduleUnderTest() }
        AdminAccess.grantAdmin("u1")
        val token = client.login("alex@example.com")
        val big = ByteArray(640 * 1024) { 0x00 }
        val resp = client.post("/api/plugins/wasm/dry-run") {
            header(HttpHeaders.Authorization, bearer(token))
            contentType(ContentType.Application.Json)
            setBody(body(Base64.getEncoder().encodeToString(big)))
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, resp.status, resp.bodyAsText().take(200))
    }
}
