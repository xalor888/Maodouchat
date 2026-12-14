package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.DeviceRegistry
import com.maodouchat.server.repository.getConfirmedDeviceForAuthSession
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.SealedSenderCertificateService
import com.maodouchat.server.service.isSealedSenderEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Sealed-sender 证书签发与校验（不碰设备密钥表）。 */
internal fun Route.configureSealedSenderRoutes() {
    authenticate("auth-jwt") {
        get("/api/e2ee/sealed-sender/certificate") {
            val userId = call.requireUserId()
            if (!RuntimeConfigService.isSealedSenderEnabled()) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("sealed sender disabled"))
                return@get
            }
            val rawDeviceId = call.request.queryParameters["deviceId"]
            val requestedDeviceId = if (rawDeviceId == null) {
                null
            } else {
                val parsed = rawDeviceId.toIntOrNull()
                if (parsed == null || parsed !in 1..255) {
                    call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse("deviceId 必须在 1..255 之间", code = "INVALID_DEVICE_ID"),
                    )
                    return@get
                }
                parsed
            }
            // 签发目标只认 JWT auth_session 的 signalDeviceId 绑定，且设备必须仍为 CONFIRMED。
            // 无绑定/PENDING/REVOKED 一律 403，绝不回退到 query 参数或默认设备 1。
            val authSessionId = call.optionalAuthSessionId()
            val boundDeviceId = authSessionId?.let {
                DeviceRegistry().getConfirmedDeviceForAuthSession(userId, it)
            }
            if (boundDeviceId == null || (requestedDeviceId != null && requestedDeviceId != boundDeviceId)) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("设备未绑定到当前会话或未确认", code = "DEVICE_NOT_AUTHORIZED"),
                )
                return@get
            }
            val issued = SealedSenderCertificateService.issue(userId, boundDeviceId) ?: run {
                call.respond(HttpStatusCode.InternalServerError, ErrorResponse("failed to issue certificate"))
                return@get
            }
            call.respond(buildJsonObject {
                put("certificate", issued.certificate)
                put("expiresAt", issued.expiresAt)
                put("deviceId", issued.deviceId)
                put("userId", issued.userId)
                put("version", "v1")
            })
        }

        post("/api/e2ee/sealed-sender/verify") {
            val body = call.receiveBoundedTextOrEmpty()
            val certificate = parseSealedSenderCertificate(body)
            val verified = SealedSenderCertificateService.verify(certificate)
            call.respond(buildJsonObject {
                put("ok", verified != null)
                if (verified != null) {
                    put("userId", verified.userId)
                    put("deviceId", verified.deviceId)
                    put("expiresAt", verified.expiresAt)
                }
            })
        }
    }
}
