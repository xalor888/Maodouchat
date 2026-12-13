package com.maodouchat.server

import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentOptionalParameterRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.PathSegmentTailcardRouteSelector
import io.ktor.server.routing.PathSegmentWildcardRouteSelector
import io.ktor.server.routing.Route
import io.ktor.server.routing.Routing

/**
 * 从 Ktor 真实路由树里枚举「方法 + 完整路径」端点。
 *
 * 为什么不用源码正则：`ApiRouteSetInvarianceTest` 只认字符串字面量，`route("/api/admin") { get("/x") }`
 * 这类嵌套声明会被漏掉。路由树是唯一权威口径。
 */
object RouteSurfaceProbe {

    data class Endpoint(val method: String, val path: String, val rawPath: String) {
        override fun toString(): String = "$method $rawPath"
    }

    fun enumerate(routing: Routing): List<Endpoint> {
        val result = linkedSetOf<Endpoint>()
        routing.walk("", mutableListOf(), result)
        return result.sortedWith(compareBy({ it.path }, { it.method }))
    }

    private fun Route.walk(
        prefix: String,
        segments: MutableList<String>,
        out: MutableSet<Endpoint>,
    ) {
        for (child in children) {
            when (val selector = child.selector) {
                is PathSegmentConstantRouteSelector -> {
                    segments.add(selector.value)
                    child.collectEndpoint(segments, out)
                    child.walk(prefix, segments, out)
                    segments.removeAt(segments.lastIndex)
                }
                is PathSegmentParameterRouteSelector -> {
                    segments.add("{${selector.name}}")
                    child.collectEndpoint(segments, out)
                    child.walk(prefix, segments, out)
                    segments.removeAt(segments.lastIndex)
                }
                is PathSegmentOptionalParameterRouteSelector -> {
                    segments.add("{${selector.name}?}")
                    child.collectEndpoint(segments, out)
                    child.walk(prefix, segments, out)
                    segments.removeAt(segments.lastIndex)
                }
                is PathSegmentTailcardRouteSelector -> {
                    segments.add("{${selector.name}...}")
                    child.collectEndpoint(segments, out)
                    child.walk(prefix, segments, out)
                    segments.removeAt(segments.lastIndex)
                }
                is PathSegmentWildcardRouteSelector -> {
                    segments.add("*")
                    child.collectEndpoint(segments, out)
                    child.walk(prefix, segments, out)
                    segments.removeAt(segments.lastIndex)
                }
                is HttpMethodRouteSelector -> {
                    val path = segments.joinToString("/", prefix = "/")
                    out.add(Endpoint(selector.method.value, path, path))
                    child.walk(prefix, segments, out)
                }
                else -> child.walk(prefix, segments, out)
            }
        }
    }

    private fun Route.collectEndpoint(segments: List<String>, out: MutableSet<Endpoint>) {
        // 端点可能挂在含 method 的子节点上，由 HttpMethodRouteSelector 分支收集。
    }
}
