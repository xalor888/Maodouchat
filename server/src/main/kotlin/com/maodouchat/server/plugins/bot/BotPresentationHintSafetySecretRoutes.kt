package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post

/** Bot 提示：私密保护（sendSecretHint 已下线 410 墓碑；sendSecureHint 已收敛至 BotPresentationHintTable）。 */
internal fun Route.configureBotPresentationHintSafetySecretRoutes() {
    post("/api/bot/sendSecretHint") {
        call.respond(HttpStatusCode.Gone, ErrorResponse("sendSecretHint_removed"))
    }
}
