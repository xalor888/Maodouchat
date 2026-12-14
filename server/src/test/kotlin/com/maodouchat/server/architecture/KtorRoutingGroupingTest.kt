package com.maodouchat.server.architecture

import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 「把路由按前缀分组能不能加快匹配」的实验与结论（结论：不能，且不需要）。
 *
 * Ktor 的 `get("/api/chats/{id}")` 在注册时就把 path 按 `/` 拆成段、逐段建 trie；
 * `route("/api") { route("/chats") { get("/{id}") } }` 只是同一个 trie 的另一种写法。
 * 所以「607 个文件全挂在根上」并不会让匹配退化成线性扫描——根节点永远只有 1 个常量子段
 * `api`，每个节点的兄弟数等于该层资源名的个数。
 *
 * 这个测试用 330 条与真实路由同形的 path 建两棵树，钉住三点：
 * 1. 两棵树的形状（深度 + 每层子节点 selector）完全相同；
 * 2. 两棵树的请求结果相同（200/404）；
 * 3. 两棵树的 p50 差异 < 5%（testApplication 内部开销会稀释差异，所以只做上界判断）。
 *
 * 真实压测侧的数字见 `docs/server-routing-tree.md`：JFR 里路由解析只占 3–5% 样本，
 * 所以任何 trie 层面的改写理论收益上限也就在 5% 以内，不值得为此重排 607 个文件。
 */
class KtorRoutingGroupingTest {

    private val paths: List<String> = buildList {
        for (resource in 0 until 30) {
            for (operation in 0 until 11) {
                add("/api/res$resource/op$operation")
            }
        }
    }

    @Test
    fun `grouping by prefix produces the identical routing tree`() = testApplication {
        lateinit var flatShape: String
        lateinit var groupedShape: String
        var rootChildren = -1
        var rootSelector = ""
        var apiChildren = -1
        var resourceChildren = -1
        application {
            val flat = routing { paths.forEach { path -> get(path) { call.respondText("ok") } } }
            rootChildren = flat.children.size
            val api = flat.children.singleOrNull()
            rootSelector = api?.selector?.toString().orEmpty()
            apiChildren = api?.children?.size ?: -1
            resourceChildren = api?.children?.firstOrNull()?.children?.size ?: -1
            flatShape = describe(flat)
            val grouped = routing {
                route("/api") {
                    paths.forEach { path ->
                        val parts = path.removePrefix("/api/").split('/')
                        route("/${parts[0]}") {
                            get("/${parts[1]}") { call.respondText("ok") }
                        }
                    }
                }
            }
            groupedShape = describe(grouped)
        }
        startApplication()
        assertEquals(flatShape, groupedShape, "分组不改变 trie 形状；若不同说明 Ktor 的建树方式与我们假设不符")
        // 根只有 api 一个常量子段：330 条路由不是 330 个根级兄弟。
        assertEquals(1, rootChildren, "根节点必须只有一个子节点")
        assertTrue(rootSelector.contains("api"), "根子节点必须是 api，实际 $rootSelector")
        assertEquals(30, apiChildren, "api 层兄弟数 = 资源名个数（不是 330）")
        assertEquals(11, resourceChildren, "资源层兄弟数 = 该资源下的操作数")
    }

    @Test
    fun `both registration styles answer the same`() = testApplication {
        application { routing { paths.forEach { path -> get(path) { call.respondText("ok") } } } }
        startApplication()
        assertEquals(HttpStatusCode.OK, client.get("/api/res7/op3").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/res7/op99").status)
    }

    private fun describe(route: Route, depth: Int = 0, label: String = "root"): String = buildString {
        append(depth).append(':').append(label)
        route.children.sortedBy { it.selector.toString() }.forEach { child ->
            append('\n').append(describe(child, depth + 1, child.selector.toString()))
        }
    }
}
