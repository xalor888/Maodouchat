package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.AiMcpReadExecutor
import com.maodouchat.server.service.AiMcpService
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.routing
import io.ktor.server.routing.post

/**
 * `/v1/mcp`：MCP over HTTP 入口。
 *
 * 鉴权复用现有 access token（`auth-jwt`，与 `/api` 路由 同一套校验：签名、版本、
 * 会话撤销都生效）。请求体是单条 JSON-RPC 报文，响应体是单条 JSON-RPC 响应；
 * 通知（无 id）按 MCP 规范回 202 空体。
 */
fun Application.configureAiMcpRouting(
    userRepo: UserRepository,
    postRepo: PostRepository = PostRepository(),
    service: AiMcpService = AiMcpService()
) {
    val executor = AiMcpReadExecutor(userRepo = userRepo, postRepo = postRepo)
    routing {
    authenticate("auth-jwt") {
        post("/v1/mcp") {
            val userId = call.requireUserId()
            val body = runCatching { call.receiveText() }.getOrNull()
            if (body.isNullOrBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("empty JSON-RPC body"))
                return@post
            }
            if (body.length > AI_MCP_MAX_BODY_CHARS) {
                call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("JSON-RPC body too large"))
                return@post
            }
            val response = service.handle(body, userId, executor)
            if (response == null) {
                call.respond(HttpStatusCode.Accepted)
            } else {
                call.respondText(response.toString(), contentType = JSON_CONTENT_TYPE)
            }
        }
    }
    }
}

private const val AI_MCP_MAX_BODY_CHARS: Int = 64 * 1024

private val JSON_CONTENT_TYPE = ContentType.Application.Json
