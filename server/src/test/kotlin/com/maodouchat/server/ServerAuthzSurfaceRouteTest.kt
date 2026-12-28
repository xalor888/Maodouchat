package com.maodouchat.server

import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.routing.Routing
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `/api` 授权面完整性门禁。
 *
 * 与 `ApiRouteSetInvarianceTest` 的区别：后者只扫源码里的字符串字面量，看不到
 * `route("/api/admin") { get("/x") }` 这类嵌套声明（实测源码口径 332 条，运行时真实
 * 端点是 569 条）。本测试在真实 Ktor 路由树上枚举，因此每条新端点自动进入门禁。
 *
 * 三条断言：
 * 1. 运行时 `/api` 端点集合 == 冻结快照（防路由被误删/误改）；
 * 2. 除 [PUBLIC_ROUTES] 外，匿名请求一律 401；公开清单之外的端点一旦漏鉴权就红；
 * 3. 公开清单是精确的：清单里的端点必须真的公开（不能是 401），也不允许存在「实际公开
 *    但未登记」的端点。
 *
 * 公开清单必须逐条写明为什么公开；扩清单等于扩大攻击面，评审时应把它当安全变更看。
 */
class ServerAuthzSurfaceRouteTest : ServerAuthzMatrixSupport() {

    private data class PublicRoute(val method: String, val path: String, val reason: String)

    private val publicRoutes = listOf(
        PublicRoute("POST", "/api/auth/login", "登录凭证交换，调用方尚未持有 access token"),
        PublicRoute("POST", "/api/auth/register", "自助注册，调用方尚未持有账号"),
        PublicRoute("POST", "/api/auth/register-with-code", "邀请码注册，凭邀请码而非登录态"),
        PublicRoute("POST", "/api/auth/refresh", "用 refresh token 换 access token"),
        PublicRoute("POST", "/api/auth/logout", "撤销 refresh token，需在 access token 失效后仍可调用"),
        PublicRoute("POST", "/api/auth/send-code", "找回密码/注册验证码下发，调用方未登录"),
        PublicRoute("POST", "/api/auth/reset-password", "凭验证码重置密码，调用方未登录"),
        PublicRoute("GET", "/api/auth/oidc/status", "OIDC 开关状态探测，登录页决定是否显示第三方登录入口，不返回敏感信息"),
        PublicRoute("POST", "/api/auth/oidc/start", "OIDC 匿名登录起点，未启用固定 404，启用时按 IP 限流并签发单次 state/PKCE"),
        PublicRoute("GET", "/api/auth/oidc/callback", "OIDC 浏览器重定向回调落点，未启用固定 404，启用时按 IP 限流并单次消费 state 后签发一次性短码"),
        PublicRoute("POST", "/api/auth/oidc/exchange", "OIDC 一次性短码换取会话，未启用固定 404，启用时按 IP 限流并单次消费 code_hash"),
        PublicRoute("POST", "/api/developer-account/login", "开发者中心登录，凭邮箱密码换取 dev_session"),
        PublicRoute("POST", "/api/bot/sendSecretHint", "已下线端点，固定 410 兼容墓碑，不读写任何资源"),
        PublicRoute("GET", "/api/health", "存活探针，仅返回组件 ok/ready，无业务数据"),
        PublicRoute("GET", "/api/status", "版本与运行状态，供客户端探测可达性"),
        PublicRoute("GET", "/api/server/info", "运营方品牌/公告/注册开关，登录页需要"),
        PublicRoute("GET", "/api/public/status", "维护状态与全局横幅，未登录客户端需要"),
        PublicRoute("GET", "/api/public/updates", "客户端更新元数据（版本号/下载地址）"),
        PublicRoute("GET", "/api/public/app-update/latest.apk", "APK 下载本体，安装前必然未登录"),
        PublicRoute("GET", "/api/public/profile/{username}", "公开个人主页，字段经隐私过滤"),
        PublicRoute("GET", "/api/public/channel/{username}", "公开频道元数据发现（仅名称/简介/头像/订阅数，无消息与成员）"),
        PublicRoute("GET", "/api/public/channels", "公开频道目录检索（仅已公开且未隐藏/未封禁/群主未停权的频道元数据）"),
        PublicRoute("GET", "/api/stickers/manifest.json", "贴纸包清单，静态只读"),
        PublicRoute(
            "PUT",
            "/api/internal/app-update",
            "部署机发布 APK：Bearer 部署凭证校验，未配置 UPDATE_DEPLOY_TOKEN 时固定 404",
        ),
    )

    private suspend fun io.ktor.server.testing.ApplicationTestBuilder.startAndGetRouting(): Routing {
        lateinit var root: Routing
        application {
            moduleUnderTest()
            root = routing { }
        }
        client.get("/api/health")
        return root
    }

    private fun RouteSurfaceProbe.Endpoint.requestPath(): String = path
        .replace(Regex("\\{[^}]*\\.\\.\\.\\}"), "tail")
        .replace(Regex("\\{[^}]*\\}"), UUID.randomUUID().toString())

    @Test
    fun `runtime api route set equals the frozen snapshot`() = testApplication {
        val root = startAndGetRouting()
        val actual = RouteSurfaceProbe.enumerate(root)
            .filter { it.path.startsWith("/api/") || it.path == "/api" }
            .map { "${it.method} ${it.path}" }
            .toSet()
        val added = (actual - FROZEN_RUNTIME_API_ROUTES).sorted()
        val removed = (FROZEN_RUNTIME_API_ROUTES - actual).sorted()
        assertTrue(
            added.isEmpty() && removed.isEmpty(),
            buildString {
                appendLine("运行时 /api 端点集合与冻结快照不一致（实际 ${actual.size}，快照 ${FROZEN_RUNTIME_API_ROUTES.size}）。")
                if (added.isNotEmpty()) appendLine("  新增：$added")
                if (removed.isNotEmpty()) appendLine("  丢失：$removed")
                appendLine("  新增端点请同步 ApiRouteSurfaceSnapshot.kt，并在 PR 里说明；丢失端点通常是搬移事故。")
            },
        )
    }

    @Test
    fun `every api endpoint is auth guarded except the documented public allowlist`() = testApplication {
        val root = startAndGetRouting()
        val endpoints = RouteSurfaceProbe.enumerate(root)
            .filter { it.path.startsWith("/api/") || it.path == "/api" }
        assertTrue(endpoints.size >= 550, "只枚举到 ${endpoints.size} 条 /api 端点，路由装配不完整，门禁无效。")

        val publicByKey = publicRoutes.associateBy { "${it.method} ${it.path}" }
        val unregisteredPublic = mutableListOf<String>()
        val stalePublicEntries = publicRoutes.map { "${it.method} ${it.path}" }.toMutableSet()
        val leaked = mutableListOf<String>()

        for (endpoint in endpoints) {
            val key = "${endpoint.method} ${endpoint.path}"
            val path = endpoint.requestPath()
            val response = when (endpoint.method) {
                "GET" -> client.get(path)
                "POST" -> client.post(path) { contentType(ContentType.Application.Json) }
                "PUT" -> client.put(path) { contentType(ContentType.Application.Json) }
                "DELETE" -> client.delete(path)
                "PATCH" -> client.post(path) { contentType(ContentType.Application.Json) }
                else -> continue
            }
            val status = response.status
            val declared = publicByKey[key]
            if (declared != null) {
                stalePublicEntries.remove(key)
                if (status == HttpStatusCode.Unauthorized || status == HttpStatusCode.Forbidden || status.value >= 500) {
                    unregisteredPublic += "$key => ${status.value} ${runCatching { response.bodyAsText() }.getOrElse { "" }}"
                }
            } else {
                if (status != HttpStatusCode.Unauthorized) {
                    leaked += "$key => ${status.value} ${runCatching { response.bodyAsText() }.getOrElse { "" }.take(120)}"
                }
            }
        }

        assertTrue(
            leaked.isEmpty(),
            "以下 /api 端点对匿名请求没有返回 401（要么漏鉴权，要么应登记进公开清单并写明原因）：\n" +
                leaked.joinToString("\n"),
        )
        assertTrue(
            unregisteredPublic.isEmpty(),
            "公开清单里的端点实际并未公开（清单过期或被误加鉴权）：\n" + unregisteredPublic.joinToString("\n"),
        )
        assertTrue(
            stalePublicEntries.isEmpty(),
            "公开清单包含运行时不存在或方法与路径写错的条目：$stalePublicEntries",
        )
    }

    @Test
    fun `non member cannot reach any chat scoped endpoint`() = testApplication {
        val root = startAndGetRouting()
        val outsider = client.login("bob@example.com")
        val chatId = seedGroup(listOf("u2"), name = "Surface Matrix")
        val messageId = "m_${UUID.randomUUID().toString().replace("-", "")}"
        val attachmentResponse = client.postJson(
            "/api/attachment-uploads",
            client.login("alex@example.com"),
            """{"chatId":"$chatId","messageId":"$messageId","cipherSha256":"${"a".repeat(64)}","cipherSize":32}""",
        )
        val attachmentId = bodyJson(attachmentResponse.bodyAsText()).string("id") ?: "missing"

        val chatScoped = RouteSurfaceProbe.enumerate(root).filter { it.path.contains("{chatId}") }
        assertTrue(chatScoped.size >= 35, "群作用域端点只枚举到 ${chatScoped.size} 条，装配不完整。")
        val leaked = mutableListOf<String>()
        for (endpoint in chatScoped) {
            val path = endpoint.path
                .replace("{chatId}", chatId)
                .replace("{messageId}", messageId)
                .replace("{memberId}", "u1")
                .replace(Regex("\\{[^}]*\\.\\.\\.\\}"), "tail")
                .replace(Regex("\\{[^}]*\\}"), attachmentId)
            val response = when (endpoint.method) {
                "GET" -> client.getAuth(path, outsider)
                "POST" -> client.postJson(path, outsider, "{}")
                "PUT" -> client.putJson(path, outsider, "{}")
                "DELETE" -> client.deleteAuth(path, outsider)
                else -> continue
            }
            if (response.status.value in 200..299 || response.status.value >= 500) {
                leaked += "${endpoint.method} ${endpoint.path} => ${response.status.value} " +
                    runCatching { response.bodyAsText() }.getOrElse { "" }.take(120)
            }
        }
        assertEquals(emptyList(), leaked, "非成员访问群作用域端点未返回 4xx：\n${leaked.joinToString("\n")}")
    }
}
