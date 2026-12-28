package com.maodouchat.server

import io.ktor.client.request.get
import io.ktor.server.routing.Routing
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * **非 `/api` 前缀路由的冻结门禁**（补 `ServerAuthzSurfaceRouteTest` 的盲区）。
 *
 * 背景：`ServerAuthzSurfaceRouteTest` 与 `ApiRouteSetInvarianceTest` 都只枚举 `/api` 前缀，
 * 因此 `/.well-known/webfinger`、`/ap/channels/{username}`、`/ws`、`/.well-known/security.txt`
 * 这类公开面/协议面端点**新增或消失都不会被任何门禁发现**。
 *
 * 本测试把这些端点也冻结下来：任何新增/删除都必须同步本文件，从面保证「公开面暴露了什么」始终可审计。
 * 判定口径与既有门禁一致：`RouteSurfaceProbe.enumerate(root)`，排除 `/api` 与 `/api/` 前缀。
 */
class NonApiSurfaceRouteInvarianceTest : ServerAuthzMatrixSupport() {

    private suspend fun io.ktor.server.testing.ApplicationTestBuilder.startAndGetRouting(): Routing {
        lateinit var root: Routing
        application {
            moduleUnderTest()
            root = routing { }
        }
        client.get("/api/health")
        return root
    }

    @Test
    fun `runtime non-api route set equals the frozen snapshot`() = testApplication {
        val root = startAndGetRouting()
        val actual = RouteSurfaceProbe.enumerate(root)
            .filterNot { it.path.startsWith("/api/") || it.path == "/api" }
            .map { "${it.method} ${it.path}" }
            .toSet()
        val added = (actual - FROZEN_NON_API_ROUTES).sorted()
        val removed = (FROZEN_NON_API_ROUTES - actual).sorted()
        assertTrue(
            added.isEmpty() && removed.isEmpty(),
            buildString {
                appendLine(
                    "运行时非 /api 端点集合与冻结快照不一致（实际 ${actual.size}，快照 ${FROZEN_NON_API_ROUTES.size}）。",
                )
                if (added.isNotEmpty()) appendLine("  新增：$added")
                if (removed.isNotEmpty()) appendLine("  丢失：$removed")
                appendLine("  这些端点（公开面 / 协议面 / 运维面）不在 /api 门禁覆盖内，请同步本快照并在提交说明里写明用途。")
            },
        )
    }

    private companion object {
        /**
         * 非 `/api` 前缀的运行时端点冻结快照。
         *
         * 维护规则：新增/删除此类端点时必须同步本集合与 `docs/rescue-acceptance-matrix.md` 的公开面清单。
         */
        val FROZEN_NON_API_ROUTES: Set<String> = setOf(
            "GET /",
            "GET /.well-known/security.txt",
            "GET /.well-known/webfinger",
            "GET /admin",
            "GET /admin-assets/admin-branding.js",
            "GET /admin-assets/admin-core.js",
            "GET /admin-assets/admin-ops.js",
            "GET /admin-assets/admin-theme.js",
            "GET /admin-assets/admin.css",
            "GET /admin-assets/admin.js",
            "GET /admin-assets/logo.png",
            "GET /admin/assets/admin-branding.js",
            "GET /admin/assets/admin-core.js",
            "GET /admin/assets/admin-ops.js",
            "GET /admin/assets/admin-theme.js",
            "GET /admin/assets/admin.css",
            "GET /admin/assets/admin.js",
            "GET /admin/assets/logo.png",
            "GET /ap/channels/{username}",
            "GET /assets/channel.css",
            "GET /assets/developer.css",
            "GET /assets/developer.js",
            "GET /assets/home.css",
            "GET /assets/icon-192.png",
            "GET /assets/icon-512.png",
            "GET /assets/logo.png",
            "GET /assets/profile.css",
            "GET /assets/site.css",
            "GET /assets/style.css",
            "GET /ch/{username}",
            "GET /channels",
            "GET /developer",
            "GET /developer.html",
            "GET /faq",
            "GET /faq.html",
            "GET /health/info",
            "GET /health/live",
            "GET /health/metrics",
            "GET /health/ready",
            "GET /help",
            "GET /help.html",
            "GET /manifest.webmanifest",
            "GET /privacy",
            "GET /privacy.html",
            "GET /robots.txt",
            "GET /security",
            "GET /security.html",
            "GET /security.txt",
            "GET /sitemap.xml",
            "GET /static/stickers/{packId}/{name}",
            "GET /sw.js",
            "GET /terms",
            "GET /terms.html",
            "GET /u/{username}",
            "POST /ap/channels/{username}/inbox",
            "GET /ap/channels/{username}/followers",
            "GET /ap/channels/{username}/outbox",
        )
    }
}
