package com.maodouchat.server.plugins

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.plugins.wasm.PluginWasmSandbox
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * **插件 WASM 沙箱的干跑入口（仅管理员）**——沙箱内核的第一个生产消费方。
 *
 * 为什么要有它：`PluginWasmSandbox` 此前只被自己的单测调用，等于"写好了没人用"。
 * 运营方在上架插件模块前，可以先把它丢进来跑一次，拿到「可执行 / 被安全策略拒绝 / 超时 / 失败」的结论。
 *
 * **语义边界**：这是**干跑**，不注册、不加载、不持久化、不进消息链路；真正的插件执行链仍未接线
 * （见 `docs/rescue-roadmap.md` B6）。它挂在 `auth-jwt`（普通用户令牌）下，再用 `AdminAccess.isAdmin` 判定，
 * 因为 `/api/admin` 那一组用的是另一套 admin 令牌（两者语义不同，不能混挂）。
 */
@Serializable
private data class WasmDryRunRequest(
    val moduleBase64: String,
    val entry: String,
    val timeoutMs: Long? = null,
)

private const val MAX_MODULE_BYTES = 512 * 1024
private const val MIN_TIMEOUT_MS = 10L
private const val MAX_TIMEOUT_MS = 500L
private val wasmDryRunJson = Json { ignoreUnknownKeys = true }
private val wasmDryRunLimiter = BoundedRateLimiter()

fun Application.configurePluginWasmDryRunRoutes() {
    routing {
        authenticate("auth-jwt") {
            route("/api/plugins") {
                post("/wasm/dry-run") {
                    val userId = call.requireUserId()
                    if (!AdminAccess.isAdmin(userId)) {
                        return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("需要管理员权限"))
                    }
                    if (!wasmDryRunLimiter.acquire("$userId:wasm_dry_run", maxPerMinute = 10)) {
                        return@post call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("干跑过于频繁"))
                    }
                    val body = runCatching { call.receiveBoundedText(MAX_MODULE_BYTES * 2) }.getOrNull()
                        ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                    val req = runCatching { wasmDryRunJson.decodeFromString<WasmDryRunRequest>(body) }.getOrNull()
                        ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求 JSON 无效"))
                    if (req.entry.isBlank()) {
                        return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("entry 不能为空"))
                    }
                    val module = runCatching { Base64.getDecoder().decode(req.moduleBase64) }.getOrNull()
                        ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("moduleBase64 不是合法 base64"))
                    if (module.isEmpty()) {
                        return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("模块为空"))
                    }
                    // 按**解码后的真实字节**判限，不信 base64 长度
                    if (module.size > MAX_MODULE_BYTES) {
                        return@post call.respond(
                            HttpStatusCode.PayloadTooLarge,
                            ErrorResponse("模块超过 ${MAX_MODULE_BYTES} 字节上限"),
                        )
                    }
                    val timeoutMs = (req.timeoutMs ?: PluginWasmSandbox.Limits().timeoutMs)
                        .coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
                    val outcome = PluginWasmSandbox.run(
                        module,
                        req.entry,
                        limits = PluginWasmSandbox.Limits(timeoutMs = timeoutMs),
                    )
                    recordAdminAudit(userId, "PLUGIN_WASM_DRY_RUN", "entry=${req.entry};bytes=${module.size}")
                    call.respond(
                        buildJsonObject {
                            when (outcome) {
                                is PluginWasmSandbox.Outcome.Ok -> {
                                    put("status", "ok")
                                    put("results", buildJsonArray { outcome.results.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                                }
                                is PluginWasmSandbox.Outcome.Rejected -> {
                                    put("status", "rejected")
                                    put("reason", outcome.reason)
                                }
                                is PluginWasmSandbox.Outcome.Failed -> {
                                    put("status", "failed")
                                    put("reason", outcome.reason)
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}
