package com.maodouchat.server.plugins

import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.TurnCredentialService
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/** 通话信令·ICE：TURN 凭证下发。 */
internal fun Route.configureCallSignalingIceRoutes(
    userRepo: UserRepository,
    turnCredentialService: TurnCredentialService,
) {
    authenticate("auth-jwt") {
        get("/api/calls/ice-config") {
            val userId = call.requireUserId()
            // P1-SRV-13：ICE/TURN 凭证下发前校验封禁与禁发消息，
            // 受限用户不得刷取有效 TURN 凭据。
            if (call.rejectIfSuspended(userRepo, userId)) return@get
            if (call.rejectIfMessageRestricted(userRepo, userId)) return@get
            val callId = parseRawOrEmpty(call.request.queryParameters, "callId")
            call.respond(turnCredentialService.issue(userId, callId = callId))
        }
    }
}
