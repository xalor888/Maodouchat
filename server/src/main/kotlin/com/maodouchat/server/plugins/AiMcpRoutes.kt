package com.maodouchat.server.plugins

import com.maodouchat.server.auth.JwtConfig
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.AiMcpExecutor
import com.maodouchat.server.service.AiMcpJsonRpc
import com.maodouchat.server.service.AiMcpReadExecutor
import com.maodouchat.server.service.AiMcpReadScopeGate
import com.maodouchat.server.service.AiMcpService
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
/**
 * `/v1/mcp`：MCP 2025-06-18 over Streamable HTTP 入口。
 *
 * 鉴权复用现有 access token（`auth-jwt`，与 `/api` 路由同一套校验：签名、版本、
 * 会话撤销都生效）。每个 POST 请求体是单条 JSON-RPC 报文，响应是单条 JSON-RPC 响应；
 * 通知（无 id）按 MCP 规范回 202 空体。
 *
 * 传输能力：
 * - POST + `Accept: application/json, text/event-stream`：优先回单条 JSON；
 *   只接受 `text/event-stream` 时回一条 SSE `event: message`；
 * - GET 不提供长期 SSE 通道，按规范回 405（不是 500）；
 * - 无 `Mcp-Session-Id`（无状态），每次请求独立鉴权。
 */
fun Application.configureAiMcpRouting(
    userRepo: UserRepository,
    postRepo: PostRepository = PostRepository(),
    service: AiMcpService = AiMcpService(),
    executor: AiMcpExecutor = AiMcpReadExecutor(userRepo = userRepo, postRepo = postRepo)
) {
    routing {
        authenticate("auth-jwt") {
            post("/v1/mcp") {
                val principal = call.principal<JWTPrincipal>()
                if (principal == null) {
                    call.respondError(HttpStatusCode.Unauthorized, "Token 无效或已过期")
                    return@post
                }
                val userId = principal.payload.subject
                if (userId == null) {
                    call.respondError(HttpStatusCode.Unauthorized, "Token 无效或已过期")
                    return@post
                }
                val scopes = AiMcpReadScopeGate.effectiveScopes(
                    JwtConfig.scopeClaim(principal.payload)
                )

                val contentType = call.request.contentType()
                if (contentType.contentType != "application" &&
                    contentType.contentSubtype != "json" &&
                    !contentType.contentSubtype.endsWith("+json")
                ) {
                    call.respondError(
                        HttpStatusCode.UnsupportedMediaType,
                        "Content-Type must be application/json"
                    )
                    return@post
                }

                val requestedProtocol = call.request.headers["MCP-Protocol-Version"]
                if (requestedProtocol != null && requestedProtocol != AiMcpService.PROTOCOL_VERSION) {
                    call.respondText(
                        AiMcpJsonRpc.error(
                            null,
                            AiMcpJsonRpc.INVALID_REQUEST,
                            "Unsupported MCP-Protocol-Version: $requestedProtocol"
                        ).toString(),
                        status = HttpStatusCode.BadRequest,
                        contentType = ContentType.Application.Json
                    )
                    return@post
                }

                val acceptedTypes = call.request.headers[HttpHeaders.Accept]
                    ?.split(',')
                    ?.map { it.substringBefore(';').trim().lowercase() }
                    ?.filter { it.isNotBlank() }
                    .orEmpty()
                val acceptsJson = acceptedTypes.isEmpty() ||
                    acceptedTypes.any {
                        it == "application/json" || it == "application/*" || it == "*/*" || it.endsWith("+json")
                    }
                val acceptsSse = acceptedTypes.any { it == "text/event-stream" || it == "text/*" }
                if (!acceptsJson && !acceptsSse) {
                    call.respondError(
                        HttpStatusCode.NotAcceptable,
                        "Accept must include application/json or text/event-stream"
                    )
                    return@post
                }

                // **边读边截断**，不要先 `receiveText()` 再判长度：后者会先把整个请求体读进内存，
                // 于是一个超大 body 在被拒绝之前就已经占满堆。而且全局那道体积检查只看 Content-Length，
                // `Transfer-Encoding: chunked` 的请求根本没有这个头、直接绕过它（本会话核查发现）。
                // 复用既有的 `receiveBoundedText`（按 maxChars×4 字节预算流式读取，超限返回 null）。
                val body = call.receiveBoundedText(maxChars = AI_MCP_MAX_BODY_CHARS)
                if (body == null) {
                    call.respondError(
                        HttpStatusCode.PayloadTooLarge,
                        "JSON-RPC body too large"
                    )
                    return@post
                }

                val response = try {
                    service.handle(body, userId, scopes, executor)
                } catch (_: Throwable) {
                    AiMcpJsonRpc.error(null, AiMcpJsonRpc.INTERNAL_ERROR, "Internal error")
                }
                if (response == null) {
                    call.respond(HttpStatusCode.Accepted)
                    return@post
                }
                if (acceptsJson) {
                    call.respondText(response.toString(), contentType = ContentType.Application.Json)
                } else {
                    call.respondText(
                        "event: message\ndata: $response\n\n",
                        contentType = ContentType.parse("text/event-stream")
                    )
                }
            }

            get("/v1/mcp") {
                call.methodNotAllowed("GET SSE stream is not supported; use POST /v1/mcp")
            }
            delete("/v1/mcp") {
                call.methodNotAllowed("MCP sessions are stateless; DELETE is not supported")
            }
        }
    }
}

private suspend fun ApplicationCall.methodNotAllowed(message: String) {
    response.header(HttpHeaders.Allow, HttpMethod.Post.value)
    respondError(HttpStatusCode.MethodNotAllowed, message)
}

private suspend fun ApplicationCall.respondError(status: HttpStatusCode, message: String) {
    respondText(
        AiMcpJsonRpc.error(
            id = null,
            code = AiMcpJsonRpc.INVALID_REQUEST,
            message = message,
        ).toString(),
        status = status,
        contentType = ContentType.Application.Json
    )
}

private const val AI_MCP_MAX_BODY_CHARS: Int = 64 * 1024
