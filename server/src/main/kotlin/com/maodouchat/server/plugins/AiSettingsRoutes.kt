package com.maodouchat.server.plugins

import com.maodouchat.server.model.AiSettingsUpdateRequest
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.AiSettingsRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put

/**
 * AI 设置云同步（非敏感项）。会话历史不在这里：正文属于 E2EE 边界，
 * 上传服务端会绕过端到端加密，见 docs/ai-settings-sync.md。
 */
internal fun Route.configureAiSettingsRoutes(repository: AiSettingsRepository = AiSettingsRepository()) {
    authenticate("auth-jwt") {
        get("/api/ai/settings") {
            val userId = call.requireUserId()
            call.respond(repository.get(userId))
        }

        put("/api/ai/settings") {
            val userId = call.requireUserId()
            val request = call.receiveJsonOr400<AiSettingsUpdateRequest>() ?: return@put
            if (request.model != null && AiSettingsRepository.normalizeModel(request.model).isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("model 不能为空"))
                return@put
            }
            call.respond(repository.update(userId, request))
        }
    }
}
